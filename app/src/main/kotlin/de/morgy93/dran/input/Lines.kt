package de.morgy93.dran.input

private val BULLET = Regex("""^(?:[-*•·–—◦‣▪]\s*(?:\[[ xX]?]\s*)?|\[[ xX]?]\s*|[◯○⚪☐□◻⬜❏✓✔☑✅]\uFE0F?\s*|\d{1,2}[.)]\s+)""")
private val FOOTER = Regex("""^(?:gesendet|geteilt|sent|shared|erstellt).*(?:microsoft|to do|to-do).*|^https?://to-?do\.\S*$""", RegexOption.IGNORE_CASE)

/**
 * Zerlegt eingefügten oder geteilten Text in einzelne Einträge. Aufzählungszeichen und Kästchen
 * fallen weg, damit auch eine aus Microsoft To Do geteilte Liste sauber ankommt.
 */
fun splitLines(text: String): List<String> {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !FOOTER.matches(it) }
    if (lines.size < 2) return lines
    return lines.map { it.replace(BULLET, "").trim() }.filter { it.isNotEmpty() }
}
