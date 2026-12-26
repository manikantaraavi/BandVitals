package com.repvitals

import androidx.compose.ui.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The password field: short passwords are refused, and it settles after typing. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class PasswordTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun asksForALongEnoughPassword() {
        android.provider.Settings.Global.putFloat(rule.activity.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f); var got: String? = null
        rule.setContent { Look(false) { PasswordEntry("Lock your backup", "Write it down.", "Lock it", false, null, true, {}) { got = it } } }
        rule.waitForIdle(); rule.onNodeWithText("Lock it").assertIsNotEnabled();
        rule.onNode(hasSetTextAction()).performTextInput("a long one"); rule.waitForIdle(); rule.onNodeWithText("Lock it").assertIsEnabled().performClick(); rule.waitForIdle(); assertEquals("a long one", got)
    }
}
