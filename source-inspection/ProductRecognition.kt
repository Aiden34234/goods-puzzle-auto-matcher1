package com.example.goodspuzzleautomatcher

import android.graphics.Bitmap

data class DetectedItem(
    val label: String,
    val centerX: Float,
    val centerY: Float,
    val confidence: Float
)

data class MatchCandidate(val items: List<DetectedItem>, val confidence: Float)

/**
 * Placeholder for the game-specific computer-vision model.
 *
 * The game is 3D and asks players to drag goods onto shelves before triples clear.
 * A generic color match would cause false positives. We need a real level screenshot
 * to define the play-area crop, item proposals, occlusion handling, and a robust
 * visual similarity model before this returns actionable matches.
 */
object ProductRecognition {
    fun findTriple(bitmap: Bitmap): MatchCandidate? {
        // Safe by design: no unvalidated detections, therefore no accidental gestures.
        return null
    }
}
