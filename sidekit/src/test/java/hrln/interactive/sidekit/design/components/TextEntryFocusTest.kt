package hrln.interactive.sidekit.design.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import hrln.interactive.sidekit.design.action.SideAction
import hrln.interactive.sidekit.design.canvas.SidekitCanvas
import hrln.interactive.sidekit.design.input.Keypad
import hrln.interactive.sidekit.design.input.KeypadModule
import hrln.interactive.sidekit.design.input.T9Words
import hrln.interactive.sidekit.design.theme.SidekitTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * While the on-screen keyboard is up, the whole screen becomes one text bar fed by the focused
 * field. It must inherit the field, keep the screen out of its way, and run the field's action.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class TextEntryFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the keyboard bar replaces the screen while the ime is up`() {
        show(imeVisible = true)
        compose.onNodeWithTag(TEXT_ENTRY_TAG).assertExists()
        compose.onNodeWithTag(TEXT_ENTRY_FIELD_TAG).assertIsFocused()
        compose.onNodeWithText("Sign in").assertDoesNotExist()
    }

    @Test
    fun `the screen stays as it is without the ime`() {
        show(imeVisible = false)
        compose.onNodeWithTag(TEXT_ENTRY_TAG).assertDoesNotExist()
        compose.onNodeWithText("Sign in").assertExists()
    }

    @Test
    fun `a screen that owns the keyboard keeps its own layout`() {
        show(imeVisible = true, keyboardFocusBar = false)
        compose.onNodeWithTag(TEXT_ENTRY_TAG).assertDoesNotExist()
        compose.onNodeWithText("Sign in").assertExists()
    }

    @Test
    fun `the bar inherits the field's label and placeholder`() {
        show(imeVisible = true, label = "Server", placeholder = "host:port")
        compose.onNodeWithText("Server").assertExists()
        compose.onNodeWithText("host:port").assertExists()
    }

    @Test
    fun `typing in the bar writes to the field's state`() {
        val state = TextFieldState()
        show(imeVisible = true, state = state)
        compose.onNodeWithTag(TEXT_ENTRY_FIELD_TAG).performTextInput("music.example")
        compose.runOnIdle { assertEquals("music.example", state.text.toString()) }
    }

    @Test
    fun `the bar's Next hands typing on`() {
        var next = 0
        show(imeVisible = true, imeAction = ImeAction.Next, onNext = { next++ })
        compose.onNodeWithTag(TEXT_ENTRY_FIELD_TAG).performImeAction()
        compose.runOnIdle { assertEquals(1, next) }
    }

    @Test
    fun `the rail steps through the form's fields`() {
        compose.setContent {
            CompositionLocalProvider(LocalImeVisible provides true) {
                SidekitCanvas {
                    SidekitTheme {
                        SidekitScaffold(title = "Sign in") { padding ->
                            Column(Modifier.padding(padding)) {
                                SidekitTextField(
                                    TextFieldState(),
                                    label = "Server",
                                    autoFocus = true,
                                    singleLine = true,
                                    imeAction = ImeAction.Next
                                )
                                SidekitTextField(
                                    TextFieldState(),
                                    label = "Username",
                                    singleLine = true,
                                    imeAction = ImeAction.Next
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("1 / 2").assertExists()
        compose.onNodeWithTag(TEXT_ENTRY_NEXT_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("2 / 2").assertExists()
        compose.onNodeWithText("Username").assertExists()
    }

    @Test
    fun `the rail runs the screen's main action`() {
        var saves = 0
        show(
            imeVisible = true,
            actions = listOf(SideAction.save("save", "Save") { saves++ })
        )
        compose.onNodeWithTag(TEXT_ENTRY_PRIMARY_TAG).performClick()
        compose.waitForIdle()
        assertEquals(1, saves)
        compose.onNodeWithTag(TEXT_ENTRY_TAG).assertDoesNotExist()
    }

    @Test
    fun `a keypad digit stays in the bar instead of taking the field behind it`() {
        val state = TextFieldState()
        lateinit var keypad: Keypad
        compose.setContent {
            val scope = rememberCoroutineScope()
            keypad = remember { Keypad.forTesting(scope, T9Words.parse("hello"), KeypadModule.T9) }
            CompositionLocalProvider(LocalImeVisible provides true) {
                SidekitCanvas(keypad = keypad) {
                    SidekitTheme {
                        SidekitScaffold(title = "Sign in") {
                            SidekitTextField(
                                state,
                                label = "Server",
                                autoFocus = true,
                                singleLine = true,
                                // The form's main field: without the touch keyboard its keys would
                                // start typing there, taking focus from the bar.
                                focusOnKeypad = true
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val event = android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_1, 0)
        compose.runOnIdle {
            // T9 would type "." for 1 and focus the field behind the bar; the touch keyboard owns
            // the key, so it is left to the platform and nothing is typed by the keypad.
            assertFalse(keypad.dispatch(event))
            assertEquals("", state.text.toString())
        }
        compose.onNodeWithTag(TEXT_ENTRY_TAG).assertExists()
        compose.onNodeWithTag(TEXT_ENTRY_FIELD_TAG).assertIsFocused()
    }

    @Test
    fun `the bar's Done finishes the field and gives the screen back`() {
        var done = 0
        show(imeVisible = true, onDone = { done++ })
        compose.onNodeWithTag(TEXT_ENTRY_FIELD_TAG).performImeAction()
        compose.waitForIdle()
        assertEquals(1, done)
        compose.onNodeWithTag(TEXT_ENTRY_TAG).assertDoesNotExist()
        compose.onNodeWithText("Sign in").assertExists()
    }

    private fun show(
        imeVisible: Boolean,
        label: String? = "Server",
        placeholder: String? = "host:port",
        state: TextFieldState = TextFieldState(),
        imeAction: ImeAction = ImeAction.Done,
        keyboardFocusBar: Boolean = true,
        onNext: (() -> Unit)? = null,
        onDone: (() -> Unit)? = null,
        actions: List<SideAction> = emptyList()
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalImeVisible provides imeVisible) {
                SidekitCanvas {
                    SidekitTheme {
                        SidekitScaffold(title = "Sign in", actions = actions) {
                            SidekitTextField(
                                state,
                                label = label,
                                placeholder = placeholder,
                                autoFocus = true,
                                singleLine = true,
                                imeAction = imeAction,
                                keyboardFocusBar = keyboardFocusBar,
                                onNext = onNext,
                                onDone = onDone
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
