package com.js8call.example.ui

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.js8call.example.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MainActivitySmokeTest {
    @Test fun appStarts() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            assertEquals(Lifecycle.State.RESUMED, s.state)
        }
    }
}
