package me.rerere.rikkahub.ui.components.richtext

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import me.rerere.ui.richtext.DiffView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class DiffViewWrapTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val longLine = "+" + "x".repeat(80)
    private val diff = "--- a/demo.kt\n+++ b/demo.kt\n@@ -1,1 +1,1 @@\n-old line\n$longLine"
    private var hostActivity: ComponentActivity? = null

    @Before
    fun launchHost() {
        // MIUI 会拦截应用 UID 的后台 Activity 启动，标准 createComposeRule 会一直停在
        // startActivitySync；改由 shell 身份启动测试宿主 Activity，内容仍由本测试挂载。
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val descriptor = instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n $packageName/androidx.activity.ComponentActivity"
        )
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        val resumed = AtomicReference<ComponentActivity>()
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<ComponentActivity>()
                .lastOrNull()
                ?.let(resumed::set)
        }
        hostActivity = checkNotNull(resumed.get()) { "ComponentActivity did not resume" }
    }

    @After
    fun finishHost() {
        hostActivity?.let { activity ->
            InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.finish() }
        }
        hostActivity = null
    }

    @Test
    fun wrapKeepsSignInGutter() {
        setDiff(autoWrap = true)

        val layout = compose.onNodeWithText(longLine).textLayout()
        assertTrue(layout.lineCount > 1)
        val secondLineLeft = layout.getBoundingBox(layout.getLineStart(1)).left
        assertTrue("second line starts at $secondLineLeft", secondLineLeft > 0f)
    }

    @Test
    fun wrapOffKeepsSingleLine() {
        setDiff(autoWrap = false)

        val layout = compose.onNodeWithText(longLine).textLayout()
        assertEquals(1, layout.lineCount)
    }

    private fun setDiff(autoWrap: Boolean) {
        val activity = checkNotNull(hostActivity)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    DiffView(
                        diff = diff,
                        modifier = Modifier.width(180.dp),
                        autoWrap = autoWrap,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }
}
