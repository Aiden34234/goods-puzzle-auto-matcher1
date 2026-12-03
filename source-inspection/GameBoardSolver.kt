package com.example.goodspuzzleautomatcher

/**
 * Game-specific planning model.
 *
 * The vision layer must populate these structures from each fresh screen capture.
 * Coordinates are physical screen pixels. The planner never guesses a destination:
 * it only returns a move when a visible source and an empty destination are supplied.
 */
data class BoardProduct(
    val type: String,
    val centerX: Float,
    val centerY: Float,
    val isAccessible: Boolean,
    val confidence: Float
)

data class TrayProduct(
    val type: String,
    val centerX: Float,
    val centerY: Float
)

data class EmptyTraySlot(
    val centerX: Float,
    val centerY: Float
)

data class GameSnapshot(
    val visibleBoardProducts: List<BoardProduct>,
    val trayProducts: List<TrayProduct>,
    val emptyTraySlots: List<EmptyTraySlot>
)

data class PlannedMove(
    val productType: String,
    val sourceX: Float,
    val sourceY: Float,
    val destinationX: Float,
    val destinationY: Float,
    val reason: String
)

object GameBoardSolver {
    private const val MIN_VISION_CONFIDENCE = 0.90f

    /**
     * Chooses one safe two-tap move:
     * 1) tap an accessible board product
     * 2) tap a known-empty tray slot
     *
     * The game clears a triple automatically, so completing an existing pair
     * receives the highest priority. The caller must capture a new frame after
     * every move and rebuild GameSnapshot; never reuse stale coordinates.
     */
    fun planNextMove(snapshot: GameSnapshot): PlannedMove? {
        if (snapshot.emptyTraySlots.isEmpty()) return null

        val candidates = snapshot.visibleBoardProducts.filter {
            it.isAccessible && it.confidence >= MIN_VISION_CONFIDENCE
        }
        if (candidates.isEmpty()) return null

        val trayCounts = snapshot.trayProducts.groupingBy { it.type }.eachCount()
        val accessibleCounts = candidates.groupingBy { it.type }.eachCount()

        // A product that completes a pair already in the tray should be collected first.
        val completingTriple = candidates
            .filter { (trayCounts[it.type] ?: 0) == 2 }
            .maxByOrNull { it.confidence }

        val chosen = completingTriple ?: candidates.maxWithOrNull(
            compareBy<BoardProduct> {
                // Prefer a type already represented once in the tray, but avoid
                // adding a fourth copy (which should not be possible after a clear).
                when (trayCounts[it.type] ?: 0) {
                    1 -> 3
                    0 -> 2
                    else -> 0
                }
            }.thenBy {
                // Prefer types with more currently accessible copies: more likely
                // to be completable without filling the tray with isolated items.
                accessibleCounts[it.type] ?: 0
            }.thenBy { it.confidence }
        ) ?: return null

        val destination = snapshot.emptyTraySlots.firstOrNull() ?: return null
        val reason = if ((trayCounts[chosen.type] ?: 0) == 2) {
            "Completes a triple and should clear three tray positions"
        } else {
            "Best available match opportunity while preserving open tray space"
        }

        return PlannedMove(
            productType = chosen.type,
            sourceX = chosen.centerX,
            sourceY = chosen.centerY,
            destinationX = destination.centerX,
            destinationY = destination.centerY,
            reason = reason
        )
    }
}
