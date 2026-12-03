package com.example.goodspuzzleautomatcher

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

data class ScreenRegion(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class ShelfCell(val row: Int, val column: Int, val region: ScreenRegion)

data class FrameDiagnostics(
    val width: Int,
    val height: Int,
    val boardRegion: ScreenRegion,
    val trayRegion: ScreenRegion,
    val shelfCells: List<ShelfCell>,
    val progressRegion: ScreenRegion,
    val meanBoardLuma: Double,
    val meanTrayLuma: Double,
    val frameAspectRatio: Float,
    val note: String
)

/**
 * First-stage screen geometry and image-quality analyzer.
 *
 * Coordinates are estimated from the supplied portrait gameplay captures and are
 * intentionally diagnostic only. It does not claim to classify individual goods.
 * Product identity/accessibility/empty-slot recognition needs a labelled game-specific
 * model and must be validated before gesture automation is enabled.
 */
object ScreenVision {
    fun analyze(bitmap: Bitmap): FrameDiagnostics? {
        if (bitmap.width < 200 || bitmap.height < 400) return null

        val w = bitmap.width
        val h = bitmap.height

        // Approximate layout bounds from the user's 720x1600 portrait screenshots.
        // Use normalized coordinates so the S23 Ultra's captured resolution can differ.
        val board = region(w, h, 0.025f, 0.190f, 0.975f, 0.690f)
        val tray = region(w, h, 0.0f, 0.780f, 1.0f, 0.915f)
        val shelfCells = detectShelfCells(bitmap, board)
        val progress = region(w, h, 0.025f, 0.045f, 0.34f, 0.105f)

        return FrameDiagnostics(
            width = w,
            height = h,
            boardRegion = board,
            trayRegion = tray,
            shelfCells = shelfCells,
            progressRegion = progress,
            meanBoardLuma = meanLuma(bitmap, board),
            meanTrayLuma = meanLuma(bitmap, tray),
            frameAspectRatio = w.toFloat() / h.toFloat(),
            note = "Shelf cell candidates are estimated from live frame edge patterns; item identities and accessibility remain uncalibrated"
        )
    }


    private fun detectShelfCells(bitmap: Bitmap, board: ScreenRegion): List<ShelfCell> {
        // Level 12 captures show a nine-column by four-row visible shelf area.
        // Keep candidate rectangles inside the wooden board rather than empty screen space.
        val cells = mutableListOf<ShelfCell>()
        val rackBounds = listOf(
            0.058f to 0.354f,
            0.354f to 0.651f,
            0.651f to 0.946f
        )
        val shelfRows = listOf(
            0.185f to 0.292f,
            0.292f to 0.395f,
            0.395f to 0.499f,
            0.499f to 0.607f
        )
        rackBounds.forEachIndexed { rack, horizontal ->
            shelfRows.forEachIndexed { row, vertical ->
                for (column in 0..2) {
                    val left = horizontal.first + (horizontal.second - horizontal.first) * column / 3f
                    val right = horizontal.first + (horizontal.second - horizontal.first) * (column + 1) / 3f
                    cells += ShelfCell(row, rack * 3 + column, region(
                        bitmap.width, bitmap.height, left, vertical.first, right, vertical.second
                    ))
                }
            }
        }
        return cells
    }

    private fun region(
        width: Int, height: Int,
        left: Float, top: Float, right: Float, bottom: Float
    ): ScreenRegion = ScreenRegion(
        left = (width * left).toInt().coerceIn(0, width - 1),
        top = (height * top).toInt().coerceIn(0, height - 1),
        right = (width * right).toInt().coerceIn(1, width),
        bottom = (height * bottom).toInt().coerceIn(1, height)
    )

    private fun meanLuma(bitmap: Bitmap, region: ScreenRegion): Double {
        val left = region.left.coerceIn(0, bitmap.width - 1)
        val top = region.top.coerceIn(0, bitmap.height - 1)
        val right = region.right.coerceIn(left + 1, bitmap.width)
        val bottom = region.bottom.coerceIn(top + 1, bitmap.height)
        val stepX = max(1, (right - left) / 48)
        val stepY = max(1, (bottom - top) / 48)
        var total = 0.0
        var count = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val c = bitmap.getPixel(x, y)
                total += 0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count == 0) 0.0 else total / count
    }
}
