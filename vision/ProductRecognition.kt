package com.example.goodspuzzleautomatcher

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class VisionCandidate(val region: ScreenRegion, val descriptor: FloatArray, val confidence: Float)
data class CandidateGroup(val members: List<Int>, val similarity: Float)

/**
 * Diagnostic product proposals and visual fingerprints.
 *
 * This is classical on-device computer vision, not a trained neural network.
 * It deliberately does not issue taps or feed the game solver.
 */
object ProductRecognition {
    private const val WIDTH = 180
    private const val HEIGHT = 400

    fun detectCandidates(bitmap: Bitmap): List<VisionCandidate> {
        val small = Bitmap.createScaledBitmap(bitmap, WIDTH, HEIGHT, true)
        val hsv = FloatArray(3)
        val mask = BooleanArray(WIDTH * HEIGHT)
        val luma = FloatArray(WIDTH * HEIGHT)

        // Keep the game board, excluding most of the top HUD and lower tray.
        for (y in 42 until 320) for (x in 4 until 176) {
            val c = small.getPixel(x, y)
            Color.colorToHSV(c, hsv)
            val i = y * WIDTH + x
            val r = Color.red(c).toFloat()
            val g = Color.green(c).toFloat()
            val b = Color.blue(c).toFloat()
            luma[i] = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f

            // Include colorful goods, pale packaging, and darker blocked goods.
            // The lower saturation threshold is balanced by a value/chroma test.
            val chroma = max(r, max(g, b)) - min(r, min(g, b))
            val beigeBoard = hsv[0] in 18f..43f && hsv[1] < 0.48f && hsv[2] > 0.42f
            val neutralLight = hsv[1] < 0.19f && hsv[2] > 0.68f
            val neutralDark = hsv[1] < 0.20f && hsv[2] < 0.18f
            mask[i] = !beigeBoard && (
                (hsv[1] > 0.24f && hsv[2] > 0.13f) ||
                (hsv[1] > 0.10f && hsv[2] > 0.78f) ||
                neutralLight || neutralDark ||
                (hsv[1] > 0.10f && hsv[2] < 0.25f && chroma > 15f)
            )
        }

        // Join nearby color patches belonging to one 3D item.
        val dilated = BooleanArray(mask.size)
        for (y in 2 until HEIGHT - 2) for (x in 2 until WIDTH - 2) {
            if (mask[y * WIDTH + x]) {
                for (dy in -2..2) for (dx in -2..2) dilated[(y + dy) * WIDTH + x + dx] = true
            }
        }
        val closed = BooleanArray(mask.size)
        for (y in 2 until HEIGHT - 2) for (x in 2 until WIDTH - 2) {
            var all = true
            for (dy in -2..2) for (dx in -2..2) {
                if (!dilated[(y + dy) * WIDTH + x + dx]) all = false
            }
            closed[y * WIDTH + x] = all
        }

        val seen = BooleanArray(closed.size)
        val queue = IntArray(closed.size)
        val found = mutableListOf<VisionCandidate>()
        for (start in closed.indices) {
            if (!closed[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var minX = WIDTH
            var minY = HEIGHT
            var maxX = 0
            var maxY = 0
            var area = 0
            while (head < tail) {
                val index = queue[head++]
                val x = index % WIDTH
                val y = index / WIDTH
                minX = min(minX, x); maxX = max(maxX, x)
                minY = min(minY, y); maxY = max(maxY, y)
                area++
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx in 1 until WIDTH - 1 && ny in 1 until HEIGHT - 1) {
                        val n = ny * WIDTH + nx
                        if (closed[n] && !seen[n]) {
                            seen[n] = true
                            queue[tail++] = n
                        }
                    }
                }
            }

            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            val ratio = bw.toFloat() / bh.coerceAtLeast(1)
            val fill = area.toFloat() / (bw * bh).coerceAtLeast(1)
            if (area < 16 || bw < 3 || bh < 4 || bw > 92 || bh > 154 ||
                ratio < 0.11f || ratio > 2.80f || fill < 0.018f) continue

            // Numbered purple lock tokens are UI rather than movable goods.
            var purplePixels = 0
            for (q in 0 until tail) {
                val px = queue[q] % WIDTH
                val py = queue[q] / WIDTH
                Color.colorToHSV(small.getPixel(px, py), hsv)
                if (hsv[0] in 205f..285f && hsv[1] > 0.42f) purplePixels++
            }
            val purpleFraction = purplePixels.toFloat() / area.coerceAtLeast(1)
            if (bw <= 25 && bh <= 25 && ratio in 0.72f..1.38f &&
                fill > 0.42f && purpleFraction > 0.28f) continue

            val crop = Bitmap.createBitmap(small, minX, minY, bw, bh)
            val componentMask = BooleanArray(bw * bh)
            for (q in 0 until tail) {
                val px = queue[q] % WIDTH
                val py = queue[q] / WIDTH
                componentMask[(py - minY) * bw + (px - minX)] = true
            }
            val descriptor = describe(crop, componentMask)
            crop.recycle()

            val sx = bitmap.width / WIDTH.toFloat()
            val sy = bitmap.height / HEIGHT.toFloat()
            val padX = max(1, bw / 20)
            val padY = max(1, bh / 20)
            val box = ScreenRegion(
                ((minX - padX).coerceAtLeast(0) * sx).toInt(),
                ((minY - padY).coerceAtLeast(0) * sy).toInt(),
                ((maxX + 1 + padX).coerceAtMost(WIDTH) * sx).toInt(),
                ((maxY + 1 + padY).coerceAtMost(HEIGHT) * sy).toInt()
            )
            // This is a proposal-quality score, not a probability of correct identity.
            val confidence = (0.28f + min(0.38f, fill * 0.42f) +
                min(0.22f, area / 1500f * 0.22f)).coerceIn(0f, 0.88f)
            found += VisionCandidate(box, descriptor, confidence)
        }
        small.recycle()

        // Prefer larger coherent proposals and suppress near-duplicate boxes.
        val sorted = found.sortedByDescending {
            (it.region.right - it.region.left) * (it.region.bottom - it.region.top)
        }
        val kept = mutableListOf<VisionCandidate>()
        for (candidate in sorted) {
            if (kept.none { intersectionOverUnion(it.region, candidate.region) > 0.72f }) {
                kept += candidate
            }
            if (kept.size >= 110) break
        }
        return kept
    }

    /**
     * Group by a combination of color distribution, spatial color layout,
     * silhouette proportions, and HOG-like edge orientation features.
     */
    fun groupSimilar(candidates: List<VisionCandidate>): List<CandidateGroup> {
        val used = BooleanArray(candidates.size)
        val groups = mutableListOf<CandidateGroup>()
        for (i in candidates.indices) {
            if (used[i]) continue
            val members = mutableListOf(i)
            used[i] = true
            for (j in i + 1 until candidates.size) {
                if (!used[j] && visualDistance(candidates[i].descriptor, candidates[j].descriptor) < 0.235f) {
                    members += j
                    used[j] = true
                }
            }
            if (members.size >= 2) {
                val distances = members.drop(1).map {
                    visualDistance(candidates[i].descriptor, candidates[it].descriptor)
                }
                groups += CandidateGroup(members, (1f - distances.average().toFloat()).coerceIn(0f, 1f))
            }
        }
        return groups
    }

    // Descriptor layout: 24 global HSV bins, 36 spatial color values,
    // 128 HOG values (4x4 cells x 8 directions), and aspect ratio.
    private fun describe(bitmap: Bitmap, silhouette: BooleanArray): FloatArray {
        val hist = FloatArray(24)
        val spatial = FloatArray(36)
        val hsv = FloatArray(3)
        val w = bitmap.width
        val h = bitmap.height
        val shapePixelCount = silhouette.count { it }.coerceAtLeast(1).toFloat()

        // Color fingerprints use only pixels belonging to this connected object,
        // not the shelf/background visible inside its bounding rectangle.
        for (y in 0 until h) for (x in 0 until w) {
            if (silhouette.getOrNull(y * w + x) != true) continue
            Color.colorToHSV(bitmap.getPixel(x, y), hsv)
            val hue = (hsv[0] / 360f * 8f).toInt().coerceIn(0, 7)
            val sat = if (hsv[1] < 0.35f) 0 else 1
            hist[hue * 3 + sat]++
            hist[hue * 3 + 2] += hsv[2] * 0.15f
            val gx = min(2, x * 3 / w)
            val gy = min(1, y * 2 / h)
            val k = (gy * 3 + gx) * 6
            spatial[k + hue % 4]++
            spatial[k + 4] += hsv[1]
            spatial[k + 5] += hsv[2]
        }
        for (i in hist.indices) hist[i] /= shapePixelCount
        for (i in spatial.indices step 6) {
            for (j in 0..5) spatial[i + j] /= shapePixelCount / 6f
        }

        val hog = FloatArray(128)
        val gray = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val c = bitmap.getPixel(x, y)
            gray[y * w + x] = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
        }
        if (w > 2 && h > 2) {
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val center = y * w + x
                // Ignore gradients crossing the crop boundary: those mostly describe
                // shelf/background edges rather than the product's own printed detail.
                if (silhouette.getOrNull(center) != true ||
                    silhouette.getOrNull(center - 1) != true ||
                    silhouette.getOrNull(center + 1) != true ||
                    silhouette.getOrNull(center - w) != true ||
                    silhouette.getOrNull(center + w) != true
                ) continue
                val dx = gray[center + 1] - gray[center - 1]
                val dy = gray[center + w] - gray[center - w]
                val mag = sqrt(dx * dx + dy * dy)
                var angle = atan2(dy, dx)
                if (angle < 0f) angle += Math.PI.toFloat()
                if (angle >= Math.PI.toFloat()) angle -= Math.PI.toFloat()
                val bin = (angle / Math.PI.toFloat() * 8f).toInt().coerceIn(0, 7)
                val cx = min(3, x * 4 / w)
                val cy = min(3, y * 4 / h)
                hog[(cy * 4 + cx) * 8 + bin] += mag
            }
        }
        for (cell in 0 until 16) {
            var norm = 0f
            for (b in 0 until 8) norm += hog[cell * 8 + b] * hog[cell * 8 + b]
            norm = sqrt(norm).coerceAtLeast(0.0001f)
            for (b in 0 until 8) hog[cell * 8 + b] /= norm
        }
        val occupancy = FloatArray(36)
        val radial = FloatArray(12)
        var count = 0
        var sumX = 0f
        var sumY = 0f
        for (y in 0 until h) for (x in 0 until w) {
            if (silhouette.getOrNull(y * w + x) == true) {
                count++
                sumX += x.toFloat()
                sumY += y.toFloat()
                val cx = min(5, x * 6 / w)
                val cy = min(5, y * 6 / h)
                occupancy[cy * 6 + cx]++
            }
        }
        val pixelsInShape = count.coerceAtLeast(1).toFloat()
        for (i in occupancy.indices) occupancy[i] /= pixelsInShape
        val centerX = sumX / pixelsInShape
        val centerY = sumY / pixelsInShape
        // Normalize the radial contour to the object's own outer radius, not the
        // crop diagonal, so identical goods at different pixel sizes compare better.
        var objectRadius = 1f
        for (y in 0 until h) for (x in 0 until w) {
            if (silhouette.getOrNull(y * w + x) == true) {
                val dx = x - centerX
                val dy = y - centerY
                objectRadius = max(objectRadius, sqrt(dx * dx + dy * dy))
            }
        }
        for (y in 0 until h) for (x in 0 until w) {
            if (silhouette.getOrNull(y * w + x) == true) {
                val dx = x - centerX
                val dy = y - centerY
                var angle = atan2(dy, dx)
                if (angle < 0f) angle += (2.0 * Math.PI).toFloat()
                val sector = min(11, (angle / (2.0 * Math.PI).toFloat() * 12f).toInt())
                val radius = sqrt(dx * dx + dy * dy) / objectRadius
                radial[sector] = max(radial[sector], radius)
            }
        }
        val aspect = w.toFloat() / h.coerceAtLeast(1)
        val fillRatio = count.toFloat() / (w * h).coerceAtLeast(1)
        return hist + spatial + hog + occupancy + radial + floatArrayOf(aspect, fillRatio)
    }

    private fun visualDistance(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.size < 238) return 1f
        var color = 0f
        for (i in 0 until 24) color += abs(a[i] - b[i])
        color /= 24f
        var spatial = 0f
        for (i in 24 until 60) spatial += abs(a[i] - b[i])
        spatial /= 36f
        var hog = 0f
        for (i in 60 until 188) hog += abs(a[i] - b[i])
        hog /= 128f
        var silhouette = 0f
        for (i in 188 until 224) silhouette += abs(a[i] - b[i])
        silhouette /= 36f
        var contour = 0f
        for (i in 224 until 236) contour += abs(a[i] - b[i])
        contour /= 12f
        val aspect = abs(a[236] - b[236]).coerceAtMost(1f)
        val fill = abs(a[237] - b[237]).coerceAtMost(1f)
        return (0.23f * color + 0.16f * spatial + 0.29f * hog +
            0.19f * silhouette + 0.08f * contour + 0.04f * aspect + 0.01f * fill)
    }

    private fun intersectionOverUnion(a: ScreenRegion, b: ScreenRegion): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        val intersection = max(0, right - left) * max(0, bottom - top)
        if (intersection == 0) return 0f
        val areaA = (a.right - a.left) * (a.bottom - a.top)
        val areaB = (b.right - b.left) * (b.bottom - b.top)
        return intersection.toFloat() / (areaA + areaB - intersection).coerceAtLeast(1)
    }
}
