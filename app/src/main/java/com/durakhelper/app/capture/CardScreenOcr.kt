package com.durakhelper.app.capture

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.text.Text

/**
 * First-pass OCR for the player's hand area. It only reports rank candidates;
 * it intentionally does not assign a suit or mutate the card ledger.
 */
object CardScreenOcr {
    data class Candidate(val rank: String, val centerX: Int, val colorHint: String)

    fun extractRanks(bitmap: Bitmap, result: Text): List<Candidate> {
        val found = mutableListOf<Candidate>()
        val minY = (bitmap.height * 0.57f).toInt()
        val maxY = (bitmap.height * 0.88f).toInt()

        for (block in result.textBlocks) {
            for (line in block.lines) {
                for (element in line.elements) {
                    val rect = element.boundingBox ?: continue
                    val centerY = rect.centerY()
                    if (centerY !in minY..maxY) continue
                    val rank = normalizeRank(element.text) ?: continue
                    found += Candidate(rank, rect.centerX(), colorHint(bitmap, rect))
                }
            }
        }

        // Avoid reporting the same OCR box twice while retaining repeated ranks
        // on different cards (their horizontal centers are distinct).
        return found.sortedBy { it.centerX }.fold(mutableListOf()) { output, candidate ->
            val duplicate = output.any {
                it.rank == candidate.rank && kotlin.math.abs(it.centerX - candidate.centerX) < bitmap.width * 0.035f
            }
            if (!duplicate) output += candidate
            output
        }
    }

    fun normalizeRank(raw: String): String? {
        val cleaned = raw.trim().uppercase()
            .replace("О", "0")
            .replace("І", "1")
            .replace("I", "1")
            .replace(" ", "")
            .filter { it.isLetterOrDigit() }
        return when (cleaned) {
            "2", "3", "4", "5", "6", "7", "8", "9", "10" -> cleaned
            "J", "В", "B", "V" -> "J" // Cyrillic В is the common Russian abbreviation for valet.
            "Q", "Д", "D" -> "Q" // Cyrillic Д is the common Russian abbreviation for queen.
            "K", "К" -> "K"
            "A", "Т", "T" -> "A" // Cyrillic Т is the common Russian abbreviation for ace.
            else -> null
        }
    }

    private fun colorHint(bitmap: Bitmap, source: Rect): String {
        val left = (source.left - 3).coerceAtLeast(0)
        val top = (source.top - 3).coerceAtLeast(0)
        val right = (source.right + 3).coerceAtMost(bitmap.width)
        val bottom = (source.bottom + 3).coerceAtMost(bitmap.height)
        var red = 0
        var dark = 0
        for (y in top until bottom step 2) {
            for (x in left until right step 2) {
                val pixel = bitmap.getPixel(x, y)
                val r = android.graphics.Color.red(pixel)
                val g = android.graphics.Color.green(pixel)
                val b = android.graphics.Color.blue(pixel)
                if (r > 100 && r > g * 1.25 && r > b * 1.15) red++
                if (r < 100 && g < 100 && b < 100) dark++
            }
        }
        return when {
            red >= 3 && red > dark -> "красный"
            dark >= 3 -> "чёрный"
            else -> "цвет неясен"
        }
    }
}
