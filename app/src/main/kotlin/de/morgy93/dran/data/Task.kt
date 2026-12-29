package de.morgy93.dran.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

/** Wer am Zug ist: ich, jemand anderes oder vorerst niemand. */
@Serializable
enum class Section { DRAN, WARTEN, SPAETER }

@Serializable
data class Task(
    val id: String = newId(),
    val title: String,
    val note: String = "",
    val section: Section = Section.DRAN,
    /** Ab diesem Tag gehört der Eintrag nach „Dran“, egal in welchem Abschnitt er liegt. */
    @Serializable(DateSerializer::class) val date: LocalDate? = null,
    @Serializable(TimeSerializer::class) val time: LocalTime? = null,
    val repeat: Repeat? = null,
    /** Angelegt am. Bei Wartendem: wartet seit. */
    @Serializable(DateSerializer::class) val since: LocalDate,
    /** Reihenfolge im Abschnitt, kleine Werte stehen oben. */
    val rank: Long = 0,
    /** Von Hand einsortiert. Dann zählt [rank] statt der Fälligkeit. */
    val placed: Boolean = false,
    /** Für den aktuellen Termin wurde schon erinnert. */
    val reminded: Boolean = false,
    /** „Später erinnern“ in der Benachrichtigung. Der Termin selbst bleibt dabei stehen. */
    @Serializable(DateTimeSerializer::class) val snoozed: LocalDateTime? = null,
    @Serializable(DateTimeSerializer::class) val doneAt: LocalDateTime? = null,
) {
    val isDone get() = doneAt != null

    fun isDue(today: LocalDate) = date != null && !date.isAfter(today)

    /** Abschnitt, in dem der Eintrag heute steht. */
    fun place(today: LocalDate) = if (isDue(today)) Section.DRAN else section

    /** Nächste Erinnerung oder null, wenn keine mehr aussteht. Ohne Uhrzeit gilt [morning]. */
    fun remindAt(morning: LocalTime): LocalDateTime? = when {
        isDone || reminded -> null
        else -> snoozed ?: date?.atTime(time ?: morning)
    }
}

fun newId(): String = UUID.randomUUID().toString().take(8)

object DateSerializer : TextSerializer<LocalDate>("LocalDate", LocalDate::parse)
object TimeSerializer : TextSerializer<LocalTime>("LocalTime", LocalTime::parse)
object DateTimeSerializer : TextSerializer<LocalDateTime>("LocalDateTime", LocalDateTime::parse)

abstract class TextSerializer<T : Any>(name: String, private val parse: (String) -> T) : KSerializer<T> {
    override val descriptor = PrimitiveSerialDescriptor("de.morgy93.dran.$name", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: T) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): T = parse(decoder.decodeString())
}
