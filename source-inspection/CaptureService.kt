package com.example.goodspuzzleautomatcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.SystemClock
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import java.nio.ByteBuffer

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "goods_match_capture"
        private const val NOTIFICATION_ID = 71
        private const val TAG = "GoodsPuzzleVision"
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var lastAnalysisAt = 0L
    private var captureStartedAt = 0L
    private var diagnosticFramesSaved = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        captureStartedAt = SystemClock.elapsedRealtime()
        diagnosticFramesSaved = 0
        createNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Goods Puzzle Auto Matcher")
            .setContentText("Screen capture active; vision calibration mode.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, resultData)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, Handler(mainLooper))
        startVirtualDisplay()
        return START_NOT_STICKY
    }

    private fun startVirtualDisplay() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)

        reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 3)
        reader?.setOnImageAvailableListener({ imageReader ->
            val image = imageReader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                // Analyze at most 2.5 frames/second to keep heat and battery use down.
                if (now - lastAnalysisAt >= 400L) {
                    lastAnalysisAt = now
                    val bitmap = imageToBitmap(image)
                    val diagnostics = ScreenVision.analyze(bitmap)
                    if (diagnosticFramesSaved < 10 &&
              now - captureStartedAt >= 5000L + diagnosticFramesSaved * 2000L &&
              diagnostics != null
          ) {
              if (saveDiagnosticFrame(bitmap, diagnosticFramesSaved + 1)) {
                  diagnosticFramesSaved++
              }
          }

                    if (diagnostics != null) {
                        Log.i(
                            TAG,
                            "frame=${diagnostics.width}x${diagnostics.height} " +
                                "board=${diagnostics.boardRegion} tray=${diagnostics.trayRegion} " +
                                "luma(board/tray)=${diagnostics.meanBoardLuma.toInt()}/" +
                                "${diagnostics.meanTrayLuma.toInt()} " +
                                "note=${diagnostics.note}"
                        )
                    }
                    bitmap.recycle()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Frame analysis failed", e)
            } finally {
                image.close()
            }
        }, Handler(mainLooper))

        projection?.createVirtualDisplay(
            "GoodsPuzzleCapture",
            metrics.widthPixels,
            metrics.heightPixels,
            metrics.densityDpi,
            android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface,
            null,
            Handler(mainLooper)
        )
    }

    private fun saveDiagnosticFrame(bitmap: Bitmap, sequence: Int): Boolean {
      try {
          val values = ContentValues().apply {
              put(MediaStore.Images.Media.DISPLAY_NAME, "GoodsPuzzle-diagnostic-${sequence}-${System.currentTimeMillis()}.jpg")
              put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
              put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GoodsPuzzleDiagnostics")
              put(MediaStore.Images.Media.IS_PENDING, 1)
          }
          val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
              ?: throw IllegalStateException("Could not create gallery image")
          contentResolver.openOutputStream(uri)?.use { output ->
              val annotated = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                    val canvas = android.graphics.Canvas(annotated)
                    val paint = android.graphics.Paint().apply {
                        color = android.graphics.Color.GREEN
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = (bitmap.width * 0.004f).coerceAtLeast(3f)
                        isAntiAlias = true
                    }
                    ScreenVision.analyze(bitmap)?.shelfCells?.forEach { cell ->
                        canvas.drawRect(cell.region.left.toFloat(), cell.region.top.toFloat(),
                            cell.region.right.toFloat(), cell.region.bottom.toFloat(), paint)
                    }
                    val changePaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.rgb(255, 145, 0)
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = (bitmap.width * 0.003f).coerceAtLeast(2f)
                    isAntiAlias = true
                }
                FrameChangeTracker.detect(bitmap).forEach { changed ->
                    canvas.drawRect(changed.left.toFloat(), changed.top.toFloat(),
                        changed.right.toFloat(), changed.bottom.toFloat(), changePaint)
                }
                val candidatePaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.YELLOW
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = (bitmap.width * 0.0035f).coerceAtLeast(2f)
                    isAntiAlias = true
                }
                val candidateText = android.graphics.Paint().apply {
                    color = android.graphics.Color.YELLOW
                    textSize = (bitmap.width * 0.022f).coerceAtLeast(12f)
                    isFakeBoldText = true
                }
                val proposals = ProductRecognition.detectCandidates(bitmap)
                val groups = ProductRecognition.groupSimilar(proposals)
                proposals.forEachIndexed { index, candidate ->
                    val box = candidate.region
                    canvas.drawRect(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat(), candidatePaint)
                    canvas.drawText(index.toString(), box.left.toFloat(), (box.top - 3).coerceAtLeast(12).toFloat(), candidateText)
                }
                Log.i(TAG, "VISION_CANDIDATES count=" + proposals.size + " similarGroups=" + groups.size)
                if (!annotated.compress(Bitmap.CompressFormat.JPEG, 92, output)) {
                  throw IllegalStateException("Could not encode diagnostic image")
              }
          } ?: throw IllegalStateException("Could not open gallery image")
          val complete = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
          contentResolver.update(uri, complete, null, null)
          Log.i(TAG, "DIAGNOSTIC_IMAGE_SAVED Pictures/GoodsPuzzleDiagnostics")
          android.os.Handler(android.os.Looper.getMainLooper()).post {
              android.widget.Toast.makeText(this, "Diagnostic frame $sequence of 10 saved", android.widget.Toast.LENGTH_LONG).show()
          }
          return true
      } catch (e: Exception) {
          Log.e(TAG, "Could not save diagnostic frame", e)
          return false
      }
  }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride

        val padded = Bitmap.createBitmap(
            paddedWidth, image.height, Bitmap.Config.ARGB_8888
        )
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Game screen capture", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        reader?.setOnImageAvailableListener(null, null)
        reader?.close()
        projection?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
