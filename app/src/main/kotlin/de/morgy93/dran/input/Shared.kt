package de.morgy93.dran.input

import de.morgy93.dran.data.Task
import java.net.URI

private val LINK = Regex("""(?:https?://|www\.)[^\s<>"„“]+[^\s<>"„“.,;:!?)\]]""", RegexOption.IGNORE_CASE)

/** Was eine andere App über „Teilen“ schickt. */
data class Shared(val text: String, val link: String = "")

/**
 * Ein einzelner Link wandert in die Notiz, damit der Titel lesbar bleibt. Der Titel ist dann der
 * übrige Text, sonst der Betreff, bei Webseiten also ihr Name. Mehrere Zeilen bleiben eine Liste.
 */
fun readShared(text: String, subject: String = ""): Shared {
    val link = LINK.findAll(text).map { it.value }.distinct().singleOrNull() ?: return Shared(text.trim())
    val rest = splitLines(text.replace(link, "")).map { it.trim(' ', ':', '-', '–', '|') }.filter { it.isNotEmpty() }
    if (rest.size > 1) return Shared(text.trim())
    return Shared(rest.singleOrNull() ?: subject.trim().ifEmpty { linkName(link) }, link)
}

/** Der erste Link in Notiz oder Titel, etwa zur Sendungsverfolgung. */
val Task.link: String? get() = LINK.find("$note\n$title")?.value?.let { if (it.startsWith("www.", true)) "https://$it" else it }

/** „dhl.de“ statt der ganzen Adresse. */
fun linkName(link: String): String =
    runCatching { URI(link.substringBefore('?')).host }.getOrNull()?.removePrefix("www.") ?: "Link"
