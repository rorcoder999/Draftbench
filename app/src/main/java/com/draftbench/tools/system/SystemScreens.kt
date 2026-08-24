package com.draftbench.tools.system

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Settings.batterySaver
import com.draftbench.data.Settings.gesturesEnabled
import com.draftbench.data.Settings.keepAwake
import com.draftbench.data.Settings.reducedMotion
import com.draftbench.tools.pdf.PdfToggle
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db

/** Feature 49 — Battery Saver. */
@Composable
fun BatterySaverScreen() {
    val c = db
    val context = LocalContext.current
    var saver by remember { mutableStateOf(context.batterySaver) }
    var motion by remember { mutableStateOf(context.reducedMotion) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DbCard {
            PdfToggle(
                "Battery saver",
                saver,
                "Halves preview resolution and skips live estimates while you drag sliders",
            ) {
                saver = it
                context.batterySaver = it
            }
            PdfToggle(
                "Reduce motion",
                motion,
                "Removes transitions. Also honoured automatically if the system setting is on",
            ) {
                motion = it
                context.reducedMotion = it
            }
        }

        DbCard {
            Text("Where the power actually goes", color = c.textSecondary, fontWeight = FontWeight.Medium)
            Text(
                "Not in saving your file — that happens once. It goes on live previews, which " +
                    "decode and re-encode an image every time a slider moves. Battery saver " +
                    "shrinks the preview to 420 px instead of 720, which is about a third of " +
                    "the pixels and roughly a third of the work.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                "The OLED theme matters more than either. On an AMOLED screen a black " +
                    "background genuinely does not light those pixels, which is why it is the " +
                    "default here rather than a style choice.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Feature 52 — Background Processing. */
@Composable
fun BackgroundScreen() {
    val c = db
    val context = LocalContext.current
    var awake by remember { mutableStateOf(context.keepAwake) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DbCard {
            PdfToggle(
                "Keep the screen on during long jobs",
                awake,
                "Stops the display sleeping while a batch is running",
            ) {
                awake = it
                context.keepAwake = it
            }
        }

        DbCard {
            Text("What happens today", color = c.textSecondary, fontWeight = FontWeight.Medium)
            Text(
                "Work runs off the main thread, so the interface stays responsive and rotating " +
                    "the phone does not restart a job. A batch survives you switching to " +
                    "another app briefly.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        DbCard {
            Text("What does not, yet", color = c.alert, fontWeight = FontWeight.Medium)
            Text(
                "There is no foreground service, so a long batch can still be killed if " +
                    "Android needs the memory while Draftbench is in the background. Until " +
                    "that is built, leave a big job on screen. The permissions for it are " +
                    "already declared — the plumbing is not written, and saying it works when " +
                    "it does not would cost you a half-finished folder.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Feature 55 — Gesture Controls. */
@Composable
fun GesturesScreen() {
    val c = db
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(context.gesturesEnabled) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DbCard {
            PdfToggle(
                "Swipe gestures",
                enabled,
                "Swipe right anywhere in a tool to go back",
            ) {
                enabled = it
                context.gesturesEnabled = it
            }
        }

        DbCard {
            Text("Available gestures", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
            Gesture("Swipe right", "Go back from a tool to the home grid")
            Gesture("Pinch", "Zoom a preview, where one is shown")
            Gesture("System back", "Always works, gestures on or off")
        }

        DbCard {
            Text("Why every gesture can be turned off", color = c.textSecondary, fontWeight = FontWeight.Medium)
            Text(
                "A swipe is easy to trigger by accident with a tremor or a prosthetic, and a " +
                    "gesture that fires when you did not mean it is worse than no gesture. " +
                    "Nothing here is gesture-only: every action has a button as well.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Feature 56 — Keyboard Shortcuts. */
@Composable
fun ShortcutsScreen() {
    val c = db
    Column(
        Modifier
            .fillMaxSize()
            .background(db.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DbCard {
            Text("Shortcuts", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
            Shortcut("/", "Jump to the search box")
            Shortcut("Esc", "Go back")
            Shortcut("Ctrl + F", "Search tools")
            Shortcut("Tab", "Move between controls")
            Shortcut("Space / Enter", "Activate the focused control")
        }

        DbCard {
            Text("With an external keyboard", color = c.textSecondary, fontWeight = FontWeight.Medium)
            Text(
                "Draftbench does not intercept keys it has no business handling, so system " +
                    "shortcuts and your keyboard's own bindings keep working. Tab order " +
                    "follows the visual order of the screen, which is also what a screen " +
                    "reader announces.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Feature 57 — Screen Reader Support. */
@Composable
fun ScreenReaderScreen() {
    val c = db
    val context = LocalContext.current
    val manager = remember {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    val running = manager?.isEnabled == true
    val spoken = manager?.isTouchExplorationEnabled == true

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DbCard {
            Text(
                if (spoken) "A screen reader is running" else "No screen reader detected",
                color = if (spoken) c.success else c.textSecondary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (spoken) {
                    "Touch exploration is on, so Draftbench announces controls as you move " +
                        "through them."
                } else if (running) {
                    "An accessibility service is active but touch exploration is off."
                } else {
                    "Turn TalkBack on in Android's accessibility settings to use Draftbench " +
                        "by voice."
                },
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        DbCard {
            Text("What is in place", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
            Item("Every control is labelled, including icon-only buttons")
            Item("Reorder buttons announce which page they move, not just \"up\"")
            Item("Touch targets are at least 48 dp")
            Item("Nothing is conveyed by colour alone — status always has words too")
            Item("Text scales to 200% without controls overlapping")
            Item("Four themes including high contrast")
        }

        DbCard {
            Text("Known gaps", color = c.alert, style = MaterialTheme.typography.labelLarge)
            Item("Live progress is not announced as a live region yet")
            Item("The signature pad needs a fingertip and has no keyboard equivalent")
            Item("Colour palette swatches announce hex codes, which is precise but verbose")
            Text(
                "These are listed rather than quietly left out, because an accessibility " +
                    "claim you cannot check is worth nothing.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun Gesture(name: String, detail: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(name, color = db.textPrimary, style = MaterialTheme.typography.bodyMedium)
        Text(
            detail,
            color = db.textTertiary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

@Composable
private fun Shortcut(keys: String, action: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            keys,
            color = db.accentLight,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(action, color = db.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Item(text: String) {
    Text(
        "•  $text",
        color = db.textSecondary,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 6.dp),
    )
}
