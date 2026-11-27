package hrln.interactive.sidekit.design

import android.os.Build
import android.view.HapticFeedbackConstants

/*
 * The two expressive haptic constants, and their fallback.
 *
 * `CONFIRM` and `REJECT` arrived in Android 11 (API 30). A device below that knows neither id, so
 * passing one to `View.performHapticFeedback` is a silent no-op — the press would answer with
 * nothing at all. Everything here is therefore resolved at runtime: the expressive tick where the
 * platform has it, the nearest ordered tick it does have below, so a destructive press still
 * buzzes differently from a confirming one.
 */

/** The tick for "that worked" or "that is armed". */
fun confirmHapticConstant(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    HapticFeedbackConstants.CONFIRM
} else {
    HapticFeedbackConstants.VIRTUAL_KEY
}

/** The tick for "that is destructive" — a warning the finger can feel before it commits. */
fun rejectHapticConstant(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    HapticFeedbackConstants.REJECT
} else {
    HapticFeedbackConstants.LONG_PRESS
}
