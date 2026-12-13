package com.ssethhyy.journey.data

import com.ssethhyy.journey.widget.WidgetRenderer
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glance columns hold at most 10 children; the widget's tap targets are one per row plus the refresh row and a gap. */
class WidgetLimitsTest {
    @Test
    fun theWidgetsTapTargetsFitInOneGlanceColumn() {
        assertTrue(WidgetRenderer.MAX_ROWS + 2 <= 10)
    }
}
