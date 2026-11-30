package com.lonnnnnng.flclash.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.lonnnnnng.flclash.ui.theme.KClashTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 作者 long：逐像素比较旧独立定位框和复用路径，必须覆盖实心过渡的镂空，不能只看线框终态。 */
class QrGlyphParityInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun copiedFinderPathsMatchOldGlyphAtEveryFillAndSize() {
        val current = AppGlyphs.qrCode
        val old = current.copy(shapes = listOf(
            GlyphBox(3f, 3f, 10.2f, 10.2f, 2.2f),
            GlyphBox(13.8f, 3f, 21f, 10.2f, 2.2f),
            GlyphBox(3f, 13.8f, 10.2f, 21f, 2.2f),
        ) + current.shapes.drop(3))
        var glyph by mutableStateOf(current)
        var fill by mutableFloatStateOf(0f)
        var size by mutableIntStateOf(24)
        var dark by mutableStateOf(false)
        compose.setContent { KClashTheme(darkTheme = dark) {
            Box(Modifier.size(72.dp).background(if (dark) Color.Black else Color.White).testTag("qr_parity"),
                contentAlignment = Alignment.Center) {
                AppGlyphIcon(glyph, Modifier.size(size.dp), tint = if (dark) Color.White else Color.Black, fillProgress = fill)
            }
        } }
        for (theme in listOf(false, true)) for (dimension in listOf(24, 40)) for (progress in listOf(0f, .25f, .5f, .75f, 1f)) {
            compose.runOnIdle { dark = theme; size = dimension; fill = progress; glyph = old }
            val baseline = compose.onNodeWithTag("qr_parity").captureToImage().asAndroidBitmap()
            compose.runOnIdle { glyph = current }
            val actual = compose.onNodeWithTag("qr_parity").captureToImage().asAndroidBitmap()
            assertTrue("字形像素必须保持：dark=$theme size=$dimension fill=$progress", baseline.sameAs(actual))
            baseline.recycle(); actual.recycle()
        }
    }
}
