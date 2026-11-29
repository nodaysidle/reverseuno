package com.nodaysidle.reverseuno.service

import com.nodaysidle.reverseuno.ui.BubbleState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillGeometryTest {
    @Test
    fun activeDictationStatesShareFixedWindowSize() {
        val recording = pillWindowSizeDp(BubbleState.RECORDING)
        assertEquals(PillWindowSizeDp(124, 52), recording)
        assertEquals(recording, pillWindowSizeDp(BubbleState.PROCESSING))
        assertEquals(recording, pillWindowSizeDp(BubbleState.SUCCESS))
        assertEquals(recording, pillWindowSizeDp(BubbleState.COPIED))
    }

    @Test
    fun idleAndErrorStatesUseFixedDiscreteSizes() {
        assertEquals(PillWindowSizeDp(44, 44), pillWindowSizeDp(BubbleState.IDLE))
        assertEquals(PillWindowSizeDp(148, 52), pillWindowSizeDp(BubbleState.ERROR))
        assertEquals(PillWindowSizeDp(148, 52), pillWindowSizeDp(BubbleState.SETUP))
    }

    @Test
    fun imeFallbackShowsInCustomEditorsWhenKeyboardIsOpen() {
        assertTrue(
            shouldShowImeFallback(
                hasIme = true,
                hasActiveNode = false,
                activePackage = "com.miui.notes",
                ownPackage = "com.nodaysidle.reverseuno",
                dismissedPackage = null,
            ),
        )
        assertFalse(
            shouldShowImeFallback(
                hasIme = false,
                hasActiveNode = false,
                activePackage = "com.miui.notes",
                ownPackage = "com.nodaysidle.reverseuno",
                dismissedPackage = null,
            ),
        )
        assertFalse(
            shouldShowImeFallback(
                hasIme = true,
                hasActiveNode = true,
                activePackage = "com.miui.notes",
                ownPackage = "com.nodaysidle.reverseuno",
                dismissedPackage = null,
            ),
        )
        assertFalse(
            shouldShowImeFallback(
                hasIme = true,
                hasActiveNode = false,
                activePackage = "com.miui.notes",
                ownPackage = "com.nodaysidle.reverseuno",
                dismissedPackage = "com.miui.notes",
            ),
        )
        assertFalse(
            shouldShowImeFallback(
                hasIme = true,
                hasActiveNode = false,
                activePackage = "com.nodaysidle.reverseuno",
                ownPackage = "com.nodaysidle.reverseuno",
                dismissedPackage = null,
            ),
        )
    }
}
