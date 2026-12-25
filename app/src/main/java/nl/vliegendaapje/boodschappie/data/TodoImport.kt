package nl.vliegendaapje.boodschappie.data

/**
 * Maakt van geplakte tekst losse taken.
 *
 *   Prioriteit:            <- kopje: wat eronder staat wordt "hoog"
 *   - Huur betalen
 *   Niet prioriteit:       <- kopje met niet/geen/laag/later: wat eronder staat wordt "laag"
 *   - Garage bellen vrijdag
 *
 * Opsommingstekens (-, •, *, 1.) worden weggehaald; snelkoppelingen als "!" en "vrijdag" werken ook.
 */
object TodoImport {
    data class Line(val title: String, val high: Boolean, val due: Long)

    private val bullet = Regex("""^(?:[-•*–·▪◦]|\d+[.)]|\[\s?[xX]?\s?])\s*""")
    private val lowWords = Regex("""\b(niet|geen|lage?|later|minder|ooit|optioneel)\b""", RegexOption.IGNORE_CASE)
    private val highWords = Regex("""(prioriteit|belangrijk|hoog|urgent|dringend|eerst)""", RegexOption.IGNORE_CASE)

    fun parse(text: String, startHigh: Boolean = false): List<Line> {
        var high = startHigh
        val out = mutableListOf<Line>()
        for (raw in text.lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            val isBullet = bullet.containsMatchIn(t)
            val looksLikeHeader = !isBullet && (t.endsWith(":") || (highWords.containsMatchIn(t) && t.split(Regex("\\s+")).size <= 4))
            if (looksLikeHeader) {
                high = when {
                    lowWords.containsMatchIn(t) -> false
                    highWords.containsMatchIn(t) -> true
                    else -> high
                }
                continue
            }
            val item = t.replace(bullet, "").trim()
            if (item.isEmpty()) continue
            val p = TodoDates.parse(item)
            if (p.title.isBlank()) continue
            out += Line(p.title, p.high ?: high, p.due ?: TodoDates.NONE)
        }
        return out
    }
}
