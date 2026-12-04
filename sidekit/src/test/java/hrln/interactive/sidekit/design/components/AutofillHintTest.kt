package hrln.interactive.sidekit.design.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.remember
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.input.KeyboardType
import androidx.test.ext.junit.runners.AndroidJUnit4
import hrln.interactive.sidekit.design.canvas.SidekitCanvas
import hrln.interactive.sidekit.design.input.Keypad
import hrln.interactive.sidekit.design.input.KeypadModule
import hrln.interactive.sidekit.design.input.T9Words
import hrln.interactive.sidekit.design.theme.SidekitTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The platform autofill picker is a window of its own and takes the cursor, and every key with it,
 * as soon as it opens. It is only offered where the on-screen keyboard is the way in; a keypad that
 * types must keep its keys.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class AutofillHintTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun `a typing keypad does not publish the autofill hint`() {
        show(KeypadModule.T9)

        assertFalse(hasAutofillHint())
    }

    @Test
    fun `the on-screen keyboard path publishes the autofill hint`() {
        show(KeypadModule.Sundial)

        assertTrue(hasAutofillHint())
    }

    private fun hasAutofillHint(): Boolean = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config.contains(SemanticsProperties.ContentType)

    private fun show(module: KeypadModule) {
        compose.setContent {
            val keypad = remember { Keypad.forTesting(scope, T9Words.parse("hello"), module) }
            SidekitCanvas(keypad = keypad) {
                SidekitTheme {
                    SidekitScaffold(title = "Sign in", actions = emptyList()) {
                        SidekitTextField(
                            TextFieldState(),
                            label = "Password",
                            autoFocus = true,
                            singleLine = true,
                            keyboardType = KeyboardType.Text,
                            contentType = ContentType.Username
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
