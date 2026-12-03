package com.lonnnnnng.flclash.ui

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.test.platform.app.InstrumentationRegistry
import com.lonnnnnng.flclash.data.Profile
import com.lonnnnnng.flclash.data.Script
import com.lonnnnnng.flclash.service.*
import com.lonnnnnng.flclash.ui.theme.KClashTheme
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 作者 long：扩展页整版在隔离状态下操作，正式 Profile 与核心服务不参与页面测试。 */
class ProfileExtensionEditorInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private var screen by mutableStateOf(ProfileExtensionUiState())
    private var dark by mutableStateOf(false)
    private var applies = 0
    private var exits = 0
    private var scriptsOpened = 0

    @Test fun rightRoundSelectionKeepsNeutralGroupAndBodyFollowsSelectionMode() {
        val restoration = StateRestorationTester(compose)
        render(restoration = restoration)
        val rows = listOf(ExtensionRule("a", "DOMAIN,first.invalid,DIRECT"), ExtensionRule("b", "DOMAIN,second.invalid,REJECT"))
        compose.runOnIdle { screen = screen.copy(settings = screen.settings.copy(rules = rows)) }
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme }
            val first = compose.onNodeWithTag("extension_rule_a")
            val second = compose.onNodeWithTag("extension_rule_b")
            val firstBounds = first.fetchSemanticsNode().boundsInWindow
            val secondBounds = second.fetchSemanticsNode().boundsInWindow
            val toggle = compose.onNodeWithTag("extension_rule_select_a").fetchSemanticsNode().boundsInWindow
            val label = compose.onNodeWithTag("extension_label_target_a", true).fetchSemanticsNode().boundsInWindow
            assertTrue("圆形选择触点位于目标右侧", toggle.left >= label.right)
            assertEquals("连续行仅由细分隔线相隔", firstBounds.bottom, secondBounds.top, 3f)
            assertTrue("双行规则不保留旧76dp空白", firstBounds.height < toggle.height * 1.25f)
            fun surfacePixel(): Int {
                val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                return image.getPixel((firstBounds.left + 8).toInt(), firstBounds.center.y.toInt()).also { image.recycle() }
            }
            compose.waitForIdle()
            val neutral = surfacePixel()
            compose.onNodeWithTag("extension_rule_select_a").performClick().assertIsOn()
            capture("vis109_rule_selected_${if (theme) "dark" else "light"}")
            assertEquals("选中只改变圆标，不染整行", neutral, surfacePixel())
            second.performClick()
            compose.onNodeWithTag("extension_rule_select_b").assertIsOn()
            compose.onNodeWithTag("extension_rule_content").assertDoesNotExist()
            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithTag("extension_rule_select_a").assertIsOn()
            compose.onNodeWithTag("extension_rule_select_b").assertIsOn()
            compose.onNodeWithTag("extension_rule_a").performClick()
            compose.onNodeWithTag("extension_rule_b").performClick()
            compose.onNodeWithTag("extension_rule_select_b").assertIsOff()
            compose.onNodeWithTag("extension_rule_b").performClick()
            compose.onNodeWithTag("extension_rule_content").assertTextContains("second.invalid")
            compose.onNodeWithTag("profile_editor_back").performClick()
            compose.runOnIdle { assertEquals(rows, screen.settings.rules); assertEquals(0, applies) }
            capture("vis109_rule_unselected_${if (theme) "dark" else "light"}")
        }
    }

    @Test fun compactRuleDragUsesMeasuredRowAndRetainsSelectionControl() {
        render()
        val rows = (0..2).map { ExtensionRule("drag$it", "DOMAIN,drag$it.invalid,DIRECT") }
        compose.runOnIdle { screen = screen.copy(settings = screen.settings.copy(rules = rows)) }
        compose.onNodeWithTag("extension_sort").performScrollTo().performClick()
        compose.onNodeWithTag("extension_rule_select_drag0").assertIsOff()
        compose.onNodeWithTag("extension_rule_drag0").performTouchInput {
            down(center); advanceEventTime(650)
            moveTo(androidx.compose.ui.geometry.Offset(center.x, center.y + height * 1.2f), 300)
            up()
        }
        compose.runOnIdle { assertEquals(listOf(rows[1], rows[0], rows[2]), screen.settings.rules) }
        compose.onNodeWithTag("extension_rule_select_drag0").performClick().assertIsOn()
        compose.onNodeWithTag("extension_rule_drag2").performClick()
        compose.onNodeWithTag("extension_rule_select_drag2").assertIsOn()
        capture("vis109_compact_sorted_selection")
    }

    @Test fun targetGroupShowsOnlyCurrentCheckAndFollowRemainsSelectableAcrossThemes() {
        render()
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme }
            compose.onNodeWithTag("extension_match_target").performScrollTo().performClick()
            compose.onNodeWithTag("extension_follow_profile").assertIsSelected()
            compose.onNodeWithTag("extension_follow_profile_selected", true).assertIsDisplayed()
            compose.onNodeWithTag("extension_target_Main_selected", true).assertDoesNotExist()
            capture("vis109_target_follow_${if (theme) "dark" else "light"}")
            compose.onNodeWithTag("extension_target_Main").performClick()
            compose.onNodeWithTag("extension_match_target").performScrollTo().performClick()
            compose.onNodeWithTag("extension_target_Main").assertIsSelected()
            compose.onNodeWithTag("extension_target_Main_selected", true).assertIsDisplayed()
            compose.onNodeWithTag("extension_follow_profile_selected", true).assertDoesNotExist()
            capture("vis109_target_main_${if (theme) "dark" else "light"}")
            compose.onNodeWithTag("extension_follow_profile").performClick()
            compose.runOnIdle { assertNull(screen.profile?.matchTarget); assertEquals(0, applies) }
        }
    }

    @Test fun bottomSearchKeepsImeSelectionAndRestorationInBothRulePages() {
        val restoration = StateRestorationTester(compose)
        render(restoration = restoration)
        compose.runOnIdle { screen = screen.copy(globalRules = (0..30).map {
            ExtensionRule("g$it", "DOMAIN,global-$it.test,DIRECT")
        }) }
        compose.onNodeWithTag("extension_global_control").performScrollTo().performClick()
        for (page in 1..2) {
            compose.runOnIdle { dark = page == 2 }
            val tag = if (page == 1) "extension_global_search" else "extension_rules_search"
            val result = if (page == 1) "extension_global_toggle_g30" else "extension_rule_g30"
            val field = compose.onNodeWithTag(tag)
            field.performClick().performTextReplacement("global-30.test")
            compose.waitUntil(5_000) { imeTop() != null }
            val dock = compose.onNodeWithTag("${tag}_dock").fetchSemanticsNode().boundsInWindow
            assertTrue("停靠搜索不得被IME覆盖", dock.bottom <= checkNotNull(imeTop()) + 1)
            assertTrue("末行不得被搜索栏遮住", compose.onNodeWithTag(result).fetchSemanticsNode().boundsInWindow.bottom <= dock.top)
            if (page == 2) compose.onNodeWithTag("extension_rule_select_g30").performClick()
            capture("vis108_search_${page}_ime")
            compose.onNodeWithTag("${tag}_clear").performClick()
            assertNotNull("清空保留键盘", imeTop())
            field.performTextReplacement("global-30.test")
            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithTag(tag).assertTextContains("global-30.test")
            compose.onNodeWithTag("${tag}_cancel").performClick()
            compose.waitUntil(5_000) { imeTop() == null }
            assertEquals("", compose.onNodeWithTag(tag).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
            if (page == 2) compose.onNodeWithTag("extension_rule_select_g30").assertIsOn()
            compose.runOnIdle { assertEquals(31, screen.globalRules.size); assertEquals(0, exits); assertEquals(0, applies) }
            capture("vis108_search_${page}_cancel")
            compose.runOnIdle { screen = screen.copy(saving = true) }
            compose.onNodeWithTag(tag).assertIsNotEnabled()
            compose.runOnIdle { screen = screen.copy(saving = false) }
            if (page == 1) compose.onNodeWithTag("extension_global_edit").performScrollTo().performClick()
        }
    }

    @Test fun targetSearchRestoresWithoutSelectingAndLongTargetRemainsReachable() {
        val restoration = StateRestorationTester(compose)
        render(restoration = restoration)
        val target = "Long target with multiple sections and a very long region label"
        compose.runOnIdle { screen = screen.copy(targets = listOf("DIRECT", target)) }
        compose.onNodeWithTag("extension_match_target").performScrollTo().performClick()
        compose.onNodeWithTag("extension_target_search").performClick().performTextReplacement("Long target")
        compose.waitUntil(5_000) { imeTop() != null }
        val dock = compose.onNodeWithTag("extension_target_search_dock").fetchSemanticsNode().boundsInWindow
        assertTrue(dock.bottom <= checkNotNull(imeTop()) + 1)
        assertTrue(compose.onNodeWithTag("extension_target_$target").fetchSemanticsNode().boundsInWindow.bottom <= dock.top)
        capture("vis108_target_ime")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("extension_target_search").assertTextContains("Long target")
        compose.onNodeWithTag("extension_target_search_cancel").performClick()
        compose.waitUntil(5_000) { imeTop() == null }
        compose.onNodeWithTag("extension_follow_profile").assertIsDisplayed()
        compose.runOnIdle { assertNull(screen.profile?.matchTarget); assertEquals(0, exits) }
        compose.onNodeWithTag("extension_target_$target").performClick()
        compose.runOnIdle { assertEquals(target, screen.profile?.matchTarget) }
        compose.onNodeWithTag("extension_match_target").assertIsDisplayed()
        // 作者 long：实际退出再进入会创建新搜索会话，已保存的目标仍需可见，取消搜索不能修改它。
        compose.onNodeWithTag("extension_match_target").performClick()
        compose.onNodeWithTag("extension_target_sheet").assertIsDisplayed()
        compose.onNodeWithTag("extension_target_$target").assertIsSelected()
        compose.onNodeWithTag("extension_target_search").performClick().performTextReplacement("no-such-target")
        compose.onNodeWithText("没有匹配的结果").assertIsDisplayed()
        compose.onNodeWithTag("extension_target_search").performTextReplacement("DIRECT")
        compose.onNodeWithTag("extension_target_DIRECT").performClick()
        compose.waitUntil(5_000) { imeTop() == null && screen.profile?.matchTarget == "DIRECT" }
        compose.onNodeWithTag("extension_match_target").performClick()
        compose.onNodeWithTag("extension_target_DIRECT").assertIsSelected()
        compose.onNodeWithTag("extension_target_close").performClick()
        compose.runOnIdle { assertEquals("DIRECT", screen.profile?.matchTarget); assertEquals(0, applies); assertEquals(0, exits) }
    }

    @Test fun ruleColumnsPreserveLogicalPayloadNoResolveAndLongTargetAcrossThemes() {
        render()
        val rules = listOf(
            ExtensionRule("logic", "AND,((NETWORK,UDP),(DST-PORT,443)),REJECT-DROP"),
            ExtensionRule("ip", "IP-CIDR,192.0.2.0/24,Long target with many regions,no-resolve"),
            ExtensionRule("match", "MATCH,DIRECT"))
        compose.runOnIdle { screen = screen.copy(settings = screen.settings.copy(rules = rules)) }
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme }
            compose.onNodeWithTag("extension_label_content_logic", true).assertTextEquals("((NETWORK,UDP),(DST-PORT,443))")
            compose.onNodeWithTag("extension_label_target_ip", true).assertTextEquals("Long target with many regions")
            compose.onNodeWithTag("extension_label_content_match", true).assertDoesNotExist()
            for (rule in rules) {
                fun bounds(part: String) = compose.onNodeWithTag("extension_label_${part}_${rule.id}", true).fetchSemanticsNode().boundsInWindow
                val row = compose.onNodeWithTag("extension_rule_${rule.id}").fetchSemanticsNode().boundsInWindow
                val target = bounds("target")
                assertTrue("类型和目标不重叠", bounds("type").right < target.left)
                assertTrue("目标至多占半行", target.width <= row.width / 2 + 1)
                assertTrue(target.right <= row.right + 1)
            }
            capture("vis108_rules_${if (theme) "dark" else "light"}")
        }
        compose.runOnIdle { assertEquals(rules, screen.settings.rules) }
    }

    private fun imeTop(): Int? {
        var result: Int? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = android.view.inspector.WindowInspector.getGlobalWindowViews().lastOrNull { it.hasWindowFocus() }
            val insets = view?.let(androidx.core.view.ViewCompat::getRootWindowInsets)
            if (view != null && insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true)
                result = view.height - insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
        }
        return result
    }

    @Test fun titleAndBodyShareDisplacementAndOneWindowAcrossForwardAndBack() {
        render()
        compose.onNodeWithTag("extension_global_control").performScrollTo().performClick()
        fun x(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo.coordinates.localToWindow(androidx.compose.ui.geometry.Offset.Zero).x
        fun title() = x("profile_page_title")
        fun body() = x("extension_global_search")
        val settledTitle = title(); val settledBody = body()
        compose.onNodeWithTag("profile_extension_back").performClick()
        compose.onNodeWithTag("extension_global_control").assertIsDisplayed()
        compose.waitForIdle()
        fun windows(): Int {
            var count = 0
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                count = android.view.inspector.WindowInspector.getGlobalWindowViews().count { it.isAttachedToWindow }
            }
            return count
        }
        val before = windows()
        fun backdrop(): Int {
            val bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            return android.graphics.Color.red(bitmap.getPixel(bitmap.width / 2, bitmap.height * 7 / 8)).also { bitmap.recycle() }
        }
        val settledBackdrop = backdrop()
        try {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("extension_global_control").performClick()
            compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(96); compose.waitForIdle()
            assertTrue(title() - settledTitle > 5f)
            assertEquals("标题和正文必须在同一动画层", title() - settledTitle, body() - settledBody, 2f)
            assertEquals(before, windows())
            compose.onNodeWithTag("profile_extension_apply").assertDoesNotExist()
            capture("vis107_chrome_forward_96")
            assertEquals("整页过渡不能透出窗口遮罩压暗底色", settledBackdrop.toFloat(), backdrop().toFloat(), 3f)
            compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
            compose.mainClock.autoAdvance = true
            compose.onNodeWithTag("extension_global_search").performClick().performTextInput("global.test")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("extension_global_edit").performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
            compose.onNodeWithTag("profile_extension_back").performClick()
            compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(96); compose.waitForIdle()
            assertTrue(title() < settledTitle)
            assertEquals(title() - settledTitle, body() - settledBody, 2f)
            assertEquals(before, windows())
            capture("vis107_chrome_back_96")
            assertEquals(settledBackdrop.toFloat(), backdrop().toFloat(), 3f)
            compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
            compose.runOnIdle { assertEquals(0, exits); assertEquals(0, applies) }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun presetsOnlyShowSelectedChecksAndRestoreWithoutApplyingAcrossThemes() {
        val restoration = StateRestorationTester(compose)
        render(current = false, restoration = restoration)
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark = theme == "dark" }
            compose.onNodeWithTag("extension_presets").performScrollTo().performClick()
            compose.onNodeWithTag("extension_preset_check_0").assertDoesNotExist()
            capture("vis107_presets_unselected_$theme")
            compose.onNodeWithTag("extension_preset_0").performClick()
            compose.onNodeWithTag("extension_preset_1").performClick()
            compose.onNodeWithTag("extension_preset_0").assertIsSelected()
            compose.onNodeWithTag("extension_preset_check_0", useUnmergedTree = true).assertExists()
            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithTag("extension_preset_0").assertIsSelected()
            compose.onNodeWithTag("extension_preset_1").assertIsSelected()
            capture("vis107_presets_selected_$theme")
            compose.onNodeWithTag("extension_preset_0").performClick()
            compose.onNodeWithTag("extension_preset_check_0", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("extension_presets_close").performClick()
            compose.runOnIdle { assertEquals(1, screen.settings.rules.size); assertEquals(0, applies) }
        }
    }

    @Test fun threePagesKeepIndependentScrollThroughBackAndRestoration() {
        val restoration = StateRestorationTester(compose)
        render(restoration = restoration)
        compose.runOnIdle { screen = screen.copy(
            settings = screen.settings.copy(rules = (0..30).map { ExtensionRule("l$it", "DOMAIN,local-$it.test,DIRECT") }),
            globalRules = (0..24).map { ExtensionRule("g$it", "DOMAIN,global-$it.test,DIRECT") }) }
        fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow.top
        compose.onNodeWithTag("extension_global_control").performScrollTo()
        val rootTop = top("extension_global_control")
        compose.onNodeWithTag("extension_global_control").performClick()
        compose.onNodeWithTag("extension_global_search").assertIsDisplayed()
        compose.onNodeWithTag("extension_global_edit").performScrollTo()
        val controlsTop = top("extension_global_edit")
        compose.onNodeWithTag("extension_global_edit").performClick()
        compose.onNodeWithTag("extension_rules_search").assertIsDisplayed()
        compose.onNodeWithTag("extension_rule_g20").performScrollTo()
        val globalTop = top("extension_rule_g20")
        capture("vis106_extension_global_scrolled")
        restoration.emulateSavedInstanceStateRestore()
        assertEquals(globalTop, top("extension_rule_g20"), 2f)
        compose.onNodeWithTag("profile_extension_back").performClick()
        assertEquals(controlsTop, top("extension_global_edit"), 2f)
        compose.onNodeWithTag("extension_global_edit").performClick()
        assertEquals(globalTop, top("extension_rule_g20"), 2f)
        compose.onNodeWithTag("profile_extension_back").performClick()
        compose.onNodeWithTag("profile_extension_back").performClick()
        assertEquals(rootTop, top("extension_global_control"), 2f)
        capture("vis106_extension_root_restored")
        compose.runOnIdle { assertEquals(31, screen.settings.rules.size); assertEquals(25, screen.globalRules.size); assertEquals(0, exits) }
    }

    @Test fun subpageTransitionsReverseAndOwnerChangeDropsOutgoingState() {
        render()
        compose.onNodeWithTag("extension_global_control").performScrollTo()
        try {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("extension_global_control").performClick()
            compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(80); compose.waitForIdle()
            val forward = compose.onNodeWithTag("extension_page_1").fetchSemanticsNode().boundsInWindow.left
            assertTrue("前进新页仍应从右侧进入", forward > 40f)
            compose.onNodeWithTag("extension_rule_select_r").assertDoesNotExist()
            capture("vis106_extension_forward_80")
            compose.onNodeWithTag("profile_extension_back").performClick()
            compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeBy(80); compose.waitForIdle()
            compose.onNodeWithTag("extension_global_search").assertDoesNotExist()
            capture("vis106_extension_reverse_80")
            compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
            compose.onNodeWithTag("extension_global_control").assertIsDisplayed()
            compose.onNodeWithTag("extension_global_control").performClick()
            compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
            compose.onNodeWithTag("extension_global_edit").performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(80); compose.waitForIdle()
            compose.runOnIdle { screen = screen.copy(profile = screen.profile!!.copy(id = 10603)) }
            compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
            compose.onNodeWithTag("profile_extension_mode_standard").assertIsDisplayed()
            compose.onNodeWithTag("extension_global_search").assertDoesNotExist()
            compose.onNodeWithTag("extension_rules_search").assertDoesNotExist()
            compose.runOnIdle { assertEquals(0, exits); assertEquals(1, screen.settings.rules.size); assertEquals(1, screen.globalRules.size) }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun filteredBatchDeleteOnlyRemovesVisibleSelectionAndKeepsHiddenSelection() {
        assertPortraitDefaultFontConfiguration()
        render()
        compose.runOnIdle { screen = screen.copy(globalRules = listOf(
            ExtensionRule("g", "DOMAIN,visible.test,DIRECT"), ExtensionRule("hidden", "DOMAIN,hidden.test,DIRECT"))) }
        compose.onNodeWithTag("extension_global_control").performScrollTo().performClick()
        compose.onNodeWithTag("extension_global_edit").performScrollTo().performClick()
        compose.onNodeWithTag("extension_rule_select_g").performClick()
        compose.onNodeWithTag("extension_select_all").performClick()
        compose.onNodeWithTag("extension_rules_search").performTextInput("visible.test")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("extension_delete_selected").performClick()
        compose.onNodeWithText("删除所选 1 条规则？").assertIsDisplayed()
        compose.onNodeWithText("删除").performClick()
        compose.runOnIdle { assertEquals(listOf("hidden"), screen.globalRules.map { it.id }) }
        compose.onNodeWithText("已选 1 项").assertIsDisplayed()
        compose.onNodeWithTag("extension_delete_selected").assertIsNotEnabled()
        compose.onNodeWithTag("extension_rules_search").performTextClearance()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("extension_rule_select_hidden").assertIsOn()
        capture("extension_batch_hidden_retained")
    }

    @Test fun failedBatchDeleteKeepsSelectionAndConfirmationForRetry() {
        assertPortraitDefaultFontConfiguration()
        val restoration = StateRestorationTester(compose)
        var calls = 0
        render(restoration = restoration, saveRules = { rules ->
            calls++
            if (calls <= 2) screen = screen.copy(error = "规则保存失败，请重试", saveResultVersion = screen.saveResultVersion + 1)
            else screen = screen.copy(settings = screen.settings.copy(rules = rules), error = null, saveResultVersion = screen.saveResultVersion + 1)
        })
        compose.onNodeWithTag("extension_rule_select_r").performScrollTo().performClick()
        compose.onNodeWithTag("extension_delete_selected").performScrollTo().performClick()
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithText("删除规则").assertIsDisplayed()
        compose.onNodeWithText("删除所选 1 条规则？").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("extension_delete_error").assertTextContains("规则保存失败，请重试")
        capture("extension_batch_failed")
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithTag("extension_delete_error").assertTextContains("规则保存失败，请重试")
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithText("删除规则").assertDoesNotExist()
        compose.runOnIdle { assertEquals(3, calls); assertTrue(screen.settings.rules.isEmpty()) }
    }

    @Test fun pendingBatchDeleteBlocksRepeatedConfirmAndCancelUntilAcknowledged() {
        assertPortraitDefaultFontConfiguration()
        val restoration = StateRestorationTester(compose)
        var calls = 0
        var pending = emptyList<ExtensionRule>()
        render(restoration = restoration, saveRules = { rules -> calls++; pending = rules; screen = screen.copy(saving = true) })
        compose.onNodeWithTag("extension_rule_select_r").performScrollTo().performClick()
        compose.onNodeWithTag("extension_delete_selected").performScrollTo().performClick()
        compose.onNodeWithTag("extension_delete_confirm").performTouchInput { click(); advanceEventTime(40); click() }
        compose.onNodeWithTag("extension_delete_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("extension_delete_cancel").assertIsNotEnabled()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("extension_delete_confirm").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, calls); assertEquals(1, screen.settings.rules.size) }
        capture("extension_batch_pending")
        compose.runOnIdle { screen = screen.copy(saving = false, settings = screen.settings.copy(rules = pending), saveResultVersion = screen.saveResultVersion + 1) }
        compose.onNodeWithText("删除规则").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, calls); assertTrue(screen.settings.rules.isEmpty()) }
    }

    @Test fun externallyRemovedRulesShrinkConfirmationAndNeverDeleteEmptySelection() {
        assertPortraitDefaultFontConfiguration()
        var calls = 0
        render(saveRules = { calls++ })
        compose.runOnIdle { screen = screen.copy(settings = screen.settings.copy(rules = screen.settings.rules + ExtensionRule("second", "DOMAIN,second.test,DIRECT"))) }
        compose.onNodeWithTag("extension_rule_select_r").performScrollTo().performClick()
        compose.onNodeWithTag("extension_select_all").performScrollTo().performClick()
        compose.onNodeWithTag("extension_delete_selected").performClick()
        compose.runOnIdle { screen = screen.copy(settings = screen.settings.copy(rules = screen.settings.rules.drop(1))) }
        compose.onNodeWithText("删除所选 1 条规则？").assertIsDisplayed()
        capture("extension_batch_external_removed")
        compose.runOnIdle { screen = screen.copy(settings = screen.settings.copy(rules = emptyList())) }
        compose.onNodeWithText("删除规则").assertDoesNotExist()
        compose.onNodeWithTag("extension_delete_selected").assertDoesNotExist()
        assertEquals(0, calls)
    }

    @Test fun selectionNeverLeaksAcrossProfileOrGlobalSubpage() {
        assertPortraitDefaultFontConfiguration()
        render()
        compose.onNodeWithTag("extension_rule_select_r").performScrollTo().performClick()
        compose.onNodeWithTag("extension_global_control").performScrollTo().performClick()
        compose.onNodeWithTag("extension_global_edit").performScrollTo().performClick()
        compose.onNodeWithText("已选 1 项").assertDoesNotExist()
        compose.onNodeWithTag("extension_rule_select_g").performClick()
        compose.onNodeWithTag("extension_delete_selected").performClick()
        compose.runOnIdle { screen = screen.copy(profile = screen.profile!!.copy(id = 2)) }
        compose.onNodeWithText("删除规则").assertDoesNotExist()
        compose.onNodeWithText("已选 1 项").assertDoesNotExist()
        compose.onNodeWithTag("profile_extension_mode_standard").assertIsDisplayed()
    }

    @Test fun externallyRemovedVisibleSelectionClosesConfirmationButKeepsHiddenChoice() {
        assertPortraitDefaultFontConfiguration()
        render()
        compose.runOnIdle { screen = screen.copy(globalRules = listOf(
            ExtensionRule("visible", "DOMAIN,visible.test,DIRECT"), ExtensionRule("hidden", "DOMAIN,hidden.test,DIRECT"))) }
        compose.onNodeWithTag("extension_global_control").performScrollTo().performClick()
        compose.onNodeWithTag("extension_global_edit").performScrollTo().performClick()
        compose.onNodeWithTag("extension_rule_select_visible").performClick()
        compose.onNodeWithTag("extension_select_all").performClick()
        compose.onNodeWithTag("extension_rules_search").performTextReplacement("visible.test")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("extension_delete_selected").performClick()
        compose.runOnIdle { screen = screen.copy(globalRules = screen.globalRules.filter { it.id == "hidden" }) }
        compose.onNodeWithText("删除规则").assertDoesNotExist()
        compose.onNodeWithText("已选 1 项").assertIsDisplayed()
        compose.onNodeWithTag("extension_rules_search").performTextClearance()
        compose.onNodeWithTag("extension_rule_select_hidden").assertIsOn()
    }

    @Test fun rulesFormReorderAndBatchDeletePersistTheDisplayedOrder() {
        assertPortraitDefaultFontConfiguration()
        render()
        compose.onNodeWithTag("extension_rule_add").performScrollTo().performClick()
        compose.onNodeWithTag("extension_rule_content").performTextInput("example.test")
        compose.onNodeWithTag("extension_rule_confirm").performClick()
        compose.runOnIdle { assertEquals("DOMAIN-SUFFIX,example.test,DIRECT", screen.settings.rules.last().value); assertEquals(2, screen.settings.rules.size) }
        compose.onNodeWithTag("extension_sort").performScrollTo().performClick()
        val id = screen.settings.rules.last().id
        compose.onNodeWithTag("extension_up_$id").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(id, screen.settings.rules.first().id) }
        compose.onNodeWithTag("extension_rule_select_$id").performScrollTo().performClick()
        compose.onNodeWithTag("extension_select_all").performScrollTo().performClick()
        compose.onNodeWithText("已选 2 项").assertIsDisplayed()
        compose.onNodeWithTag("extension_delete_selected").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.runOnIdle { assertEquals("所选规则均应删除", emptyList<ExtensionRule>(), screen.settings.rules) }
    }

    @Test fun globalControlsSearchDisableAndEditKeepStableRuleIdentity() {
        assertPortraitDefaultFontConfiguration()
        render()
        compose.onNodeWithTag("extension_global_control").performScrollTo().performClick()
        compose.onNodeWithTag("extension_global_search").performTextInput("global.test")
        compose.onNodeWithTag("extension_global_toggle_g").performClick()
        compose.runOnIdle { assertEquals(setOf("g"), screen.settings.disabledGlobalRuleIds) }
        compose.onNodeWithTag("extension_global_edit").performScrollTo().performClick()
        compose.onNodeWithTag("extension_rule_g").performScrollTo().performClick()
        compose.onNodeWithTag("extension_rule_content").performTextReplacement("changed.test")
        compose.onNodeWithTag("extension_rule_confirm").performClick()
        compose.runOnIdle {
            assertEquals("g", screen.globalRules.single().id)
            assertEquals("DOMAIN,changed.test,DIRECT", screen.globalRules.single().value)
            assertEquals(setOf("g"), screen.settings.disabledGlobalRuleIds)
        }
    }

    @Test fun standardScriptAndAppliedStatesRenderAcrossThemes() {
        assertPortraitDefaultFontConfiguration()
        render()
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark = theme == "dark"; screen = screen.copy(mode = "standard", applied = false, error = null) }
            compose.onNodeWithTag("profile_extension_mode_standard").performScrollTo()
            capture("extension_standard_$theme")
            compose.onNodeWithTag("extension_match_target").performScrollTo().performClick()
            compose.onNodeWithTag("extension_target_Main").performClick()
            compose.runOnIdle { assertEquals("Main", screen.profile?.matchTarget) }
            compose.onNodeWithTag("profile_extension_mode_script").performScrollTo().performClick()
            compose.onNodeWithTag("extension_script_9").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(9L, screen.profile?.scriptId) }
            capture("extension_script_$theme")
            compose.onNodeWithTag("extension_script_9").performClick()
            compose.runOnIdle { assertNull(screen.profile?.scriptId) }
            compose.onNodeWithTag("extension_manage_scripts").performClick()
            compose.onNodeWithTag("profile_extension_apply").performClick()
            compose.onNodeWithTag("profile_extension_apply").assertDoesNotExist()
            capture("extension_applied_$theme")
            compose.runOnIdle { screen = screen.copy(error = "配置切换失败，已恢复原配置", applied = false) }
            compose.onNodeWithTag("profile_extension_error").performScrollTo()
            capture("extension_retry_$theme")
        }
        assertEquals(2, applies); assertEquals(2, scriptsOpened)
    }

    @Test fun presetsKeepLogicalRuleAndNoncurrentProfileHasNoApplyButton() {
        assertPortraitDefaultFontConfiguration()
        render(current = false)
        compose.onNodeWithTag("profile_extension_apply").assertDoesNotExist()
        compose.onNodeWithTag("extension_presets").performScrollTo().performClick()
        compose.onNodeWithText("阻止 QUIC").performClick()
        compose.onNodeWithTag("extension_preset_confirm").performClick()
        compose.runOnIdle { assertEquals("AND,((NETWORK,UDP),(DST-PORT,443)),REJECT-DROP", screen.settings.rules.last().value) }
        compose.onNodeWithTag("profile_extension_back").performClick()
        assertEquals(1, exits); assertEquals(0, applies)
    }

    private fun render(current: Boolean = true, restoration: StateRestorationTester? = null, saveRules: ((List<ExtensionRule>) -> Unit)? = null) {
        screen = ProfileExtensionUiState(Profile.remote(1, "https://example.test/sub", "家庭与出行"),
            settings = ProfileExtensionOverrides(true, listOf(ExtensionRule("r", "DOMAIN,local.test,DIRECT"))),
            globalRules = listOf(ExtensionRule("g", "DOMAIN,global.test,DIRECT")), targets = listOf("DIRECT", "REJECT", "Main", "Local"), isCurrent = current)
        val content: @Composable () -> Unit = { KClashTheme(darkTheme = dark) {
            ProfileExtensionEditor(screen, listOf(Script(9, "工作配置脚本")), onDismiss = { exits++ },
                onApply = { applies++; screen = screen.copy(applied = true) }, onMode = { screen = screen.copy(mode = it) },
                onScript = { screen = screen.copy(profile = screen.profile?.copy(scriptId = it)) },
                onTarget = { screen = screen.copy(profile = screen.profile?.copy(matchTarget = it)) },
                onRules = { rules -> if (saveRules != null) saveRules(rules) else screen = screen.copy(settings = screen.settings.copy(rules = rules)) },
                onGlobalRules = { screen = screen.copy(globalRules = it) },
                onDisabled = { screen = screen.copy(settings = screen.settings.copy(disabledGlobalRuleIds = it)) },
                onOpenScripts = { scriptsOpened++ }, onRetry = {}, onSkipApply = { exits++ })
        } }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        android.os.SystemClock.sleep(350)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        recordVisualPng(name, ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
    }
}
