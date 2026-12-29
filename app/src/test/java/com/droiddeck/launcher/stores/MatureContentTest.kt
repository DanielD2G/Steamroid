package com.droiddeck.launcher.stores

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MatureContentTest {
    @Test fun tagNamesFromAnyStore() {
        assertTrue(matureByTags(listOf("Action", "Sexual Content")))
        assertFalse(matureByTags(listOf("Action", "FPS", "RELAXING")))
    }
}
