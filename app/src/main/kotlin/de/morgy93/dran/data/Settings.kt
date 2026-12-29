package de.morgy93.dran.data

import kotlinx.serialization.Serializable
import java.time.LocalTime

@Serializable
data class Settings(
    /** Wann an Einträge erinnert wird, die nur ein Datum haben. */
    @Serializable(TimeSerializer::class) val morning: LocalTime = LocalTime.of(9, 0),
    /** Die Frage nach Benachrichtigungen kommt nur einmal. */
    val askedToNotify: Boolean = false,
    /** Neue Versionen selbst laden und einspielen. */
    val autoUpdate: Boolean = true,
    /** Adresse der Textdatei, mit der abgeglichen wird, zum Beispiel in kDrive. */
    val textFile: String? = null,
)
