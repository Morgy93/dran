package de.morgy93.dran

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.ui.Desk
import de.morgy93.dran.ui.DranTheme
import de.morgy93.dran.ui.HomeScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/** Zeigt die Oberfläche in der Größe des Fairphone 6, mit echter Ablage in einem Testordner. */
@RunWith(RobolectricTestRunner::class)
abstract class ScreenTest {
    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    protected val store by lazy {
        Stored(File(folder.root, "a.json"), ListSerializer(Task.serializer()), emptyList(), CoroutineScope(Dispatchers.IO))
    }

    private val scope = CoroutineScope(Dispatchers.Main)

    /** Erst fertig schreiben, dann darf der Testordner weg. Was der Abbau noch auslöst, zählt nicht mehr. */
    @After
    fun finishWriting() {
        scope.cancel()
        runBlocking { store.update { it } }
    }

    protected fun show(dark: Boolean = false, keyboard: Boolean = false, content: @Composable () -> Unit) {
        if (dark) {
            RuntimeEnvironment.setQualifiers("+night")
            compose.activityRule.scenario.recreate()
        }
        val bars = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 105, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 63))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (keyboard) 860 else 0))
            .build()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
                DranTheme(content)
            }
        }
    }

    protected fun home(tasks: List<Task> = Samples.tasks, dark: Boolean = false, keyboard: Boolean = false) {
        runBlocking { store.update { tasks } }
        val desk = Desk(store, scope) { Samples.now }
        show(dark, keyboard) {
            val list by store.flow.collectAsState()
            HomeScreen(list, Samples.today, desk, {})
        }
    }

    protected fun type(text: String) {
        compose.onNodeWithText("Was steht an?").performClick()
        compose.onNodeWithContentDescription("Neuer Eintrag").performTextInput(text)
    }
}
