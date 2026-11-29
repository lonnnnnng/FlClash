package com.lonnnnnng.flclash.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.lonnnnnng.flclash.ui.theme.KClashTheme
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 作者 long：共享输入浮框用真实窗口验证中途反向、错误键盘、单次草稿提交和保存树重建，不接网络或正式库。 */
class ListEntryMotionInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val dialog = "more_list_entry_dialog"
    private val field = "more_list_entry_input"
    private val confirm = "more_list_entry_confirm"

    @Test fun entryAndEarlyCancelKeepScaleAndSingleScrimAcrossThemes() {
        assertPortraitDefaultFontConfiguration()
        var shown by mutableStateOf(false)
        var dark by mutableStateOf(false)
        var exits = 0
        compose.setContent { KClashTheme(darkTheme = dark) {
            Box(Modifier.fillMaxSize().background(dashboardPageColor()))
            if (shown) MoreListEntryDialog("添加", TextFieldValue("example.com"), null, {}, { shown = false; exits++ }, { error("取消不能提交") })
        } }
        val metrics = ins.targetContext.resources.displayMetrics
        val stableWidth = minOf(348f * metrics.density, metrics.widthPixels - 80f * metrics.density)
        fun width() = compose.onNodeWithTag(dialog).fetchSemanticsNode().boundsInWindow.width
        fun outside() = compose.onNodeWithTag("${dialog}_outside").performTouchInput { click(Offset(5f, 5f)) }
        fun backdrop(): Float = checkNotNull(ins.uiAutomation.takeScreenshot()).let { bitmap ->
            android.graphics.Color.red(bitmap.getPixel(bitmap.width / 2, bitmap.height * 7 / 8)).toFloat().also { bitmap.recycle() }
        }
        try {
            for (theme in listOf("light", "dark")) {
                compose.runOnIdle { dark = theme == "dark" }
                compose.waitForIdle(); android.os.SystemClock.sleep(300)
                val parentRed = backdrop()
                compose.mainClock.autoAdvance = false
                compose.runOnIdle { shown = true }
                compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(96); compose.waitForIdle()
                assertTrue(width() > stableWidth + 5f)
                capture("vis105_entry_96_$theme")
                outside()
                val held = width()
                compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(32); compose.waitForIdle()
                compose.onNodeWithTag(confirm).assertIsNotEnabled()
                assertEquals(held, width(), 2f)
                capture("vis105_early_exit_$theme")
                outside()
                compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
                compose.onNodeWithTag(dialog).assertDoesNotExist()
                compose.mainClock.autoAdvance = true
                compose.runOnIdle { shown = true }
                compose.waitForIdle(); android.os.SystemClock.sleep(300)
                assertEquals(stableWidth, width(), 2f)
                assertEquals(parentRed * if (dark) .52f else .8f, backdrop(), 5f)
                compose.onNodeWithTag("${dialog}_cancel").assertDoesNotExist()
                capture("vis105_settled_$theme")
                compose.mainClock.autoAdvance = false
                outside()
                compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(96); compose.waitForIdle()
                assertEquals(stableWidth, width(), 2f)
                capture("vis105_exit_96_$theme")
                compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
                compose.onNodeWithTag(dialog).assertDoesNotExist()
                compose.mainClock.autoAdvance = true
            }
            compose.runOnIdle { assertEquals(4, exits) }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun invalidImeKeepsInputAndRestoredClosingDoesNotReplayDraftCommit() {
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var mounted by mutableStateOf(true)
        var disposals = 0
        var commits = 0
        compose.setContent { if (mounted) CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
            DisposableEffect(Unit) { onDispose { disposals++ } }
            var shown by rememberSaveable { mutableStateOf(true) }
            var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
            var error by rememberSaveable { mutableStateOf<String?>(null) }
            KClashTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(dashboardPageColor()))
                if (shown) MoreListEntryDialog("添加", input, error, { input = it; error = null }, { shown = false }) {
                    if (input.text.isBlank()) { error = "值不能为空"; false } else { commits++; true }
                }
            }
        } }
        fun restore() {
            var saved: Map<String, List<Any?>> = emptyMap()
            compose.runOnIdle { saved = registry.performSave(); mounted = false }
            compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
            compose.runOnIdle { registry = SaveableStateRegistry(saved) { true }; mounted = true }
            compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
        }
        compose.onNodeWithTag(field).performClick()
        awaitIme(true)
        compose.onNodeWithTag(field).performImeAction()
        compose.onNodeWithTag("more_list_input_error").assertTextEquals("值不能为空")
        awaitIme(true)
        capture("vis105_invalid_ime")
        compose.onNodeWithTag(field).performTextReplacement("example.com")
        compose.onNodeWithTag(field).performTextInputSelection(TextRange(2, 7))
        restore()
        compose.onNodeWithTag(field).assertTextEquals("example.com")
        assertEquals(TextRange(2, 7), compose.onNodeWithTag(field).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        try {
            compose.mainClock.autoAdvance = false
            // 作者 long：同一个已取得的点击回调在重组前连续调用，才能验证同步防重放，而非仅验证下一帧按钮变灰。
            val submit = checkNotNull(compose.onNodeWithTag(confirm).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            compose.runOnIdle { submit(); submit(); assertEquals(1, commits) }
            compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(80); compose.waitForIdle()
            compose.onNodeWithTag(dialog).assertExists()
            compose.onNodeWithTag(confirm).assertIsNotEnabled()
            compose.onNodeWithTag(confirm).performTouchInput { click() }
            compose.runOnIdle { assertEquals(1, commits) }
            capture("vis105_success_fading")
            restore()
            compose.onNodeWithTag(dialog).assertDoesNotExist()
            compose.runOnIdle { assertEquals(2, disposals); assertEquals(1, commits) }
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun awaitIme(expected: Boolean) = compose.waitUntil(5_000) {
        var visible = false
        ins.runOnMainSync { visible = android.view.inspector.WindowInspector.getGlobalWindowViews().lastOrNull { it.hasWindowFocus() }
            ?.let(ViewCompat::getRootWindowInsets)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
        visible == expected
    }

    private fun capture(name: String) {
        val bitmap = checkNotNull(ins.uiAutomation.takeScreenshot())
        val bytes = ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle(); recordVisualPng(name, bytes)
    }
}
