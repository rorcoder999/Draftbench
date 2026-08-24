package com.draftbench.ui.common

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.tools.ToolRegistry
import com.draftbench.ui.theme.db

/**
 * Feature 46 — the two ends of tool chaining.
 *
 * Both halves live here because they only make sense as a pair: [SendToNextTool]
 * puts a finished file on the hand-over slot, [HandoffOffer] is how the next tool
 * picks it up. Before these existed the Tool Chaining screen could describe the
 * feature but nothing ever called `Handoff.offer`, so the slot was always empty.
 */

/**
 * Offered on a result card once a tool has written a file. Tapping it parks the
 * result for the next tool instead of making the user find it again in a picker.
 */
@Composable
fun SendToNextTool(
    uri: Uri,
    name: String,
    fromTool: String,
    mime: String,
    modifier: Modifier = Modifier,
) {
    val c = db
    var sent by remember(uri) { mutableStateOf(false) }

    Text(
        text = if (sent) "Waiting in Tool Chaining" else "Send to another tool",
        color = if (sent) c.textTertiary else c.accent,
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier.then(
            if (sent) {
                Modifier
            } else {
                Modifier.clickable {
                    Handoff.offer(uri, name, fromTool, mime)
                    sent = true
                }
            },
        ),
    )
}

/**
 * Shown at the top of a tool that can open the waiting file. It is an offer, not
 * an automatic load: silently adopting a file the user picked three screens ago
 * is how you end up editing the wrong document without noticing.
 *
 * [accepts] is the mime the tool can open, either exact or a wildcard type. Do
 * not write a wildcard mime literally in a comment: Kotlin nests block comments,
 * so the slash-star inside one silently swallows the rest of the file.
 */
@Composable
fun HandoffOffer(
    accepts: String,
    onAccept: (Uri, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = db
    // Re-read on every composition rather than remembering: the slot is filled by
    // a different screen, so a remembered value would be stale on arrival here.
    val payload = Handoff.peekFor(accepts) ?: return
    var dismissed by remember(payload.uri) { mutableStateOf(false) }
    if (dismissed) return

    DbCard(modifier = modifier) {
        Text(
            "Waiting from ${ToolRegistry.byId(payload.fromTool)?.title ?: payload.fromTool}",
            color = c.textSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            payload.name,
            color = c.textPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Use this file",
                color = c.accent,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable {
                    val taken = Handoff.consume()
                    if (taken != null) onAccept(taken.uri, taken.name)
                    dismissed = true
                },
            )
            Text(
                "Ignore",
                color = c.textTertiary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { dismissed = true },
            )
        }
    }
}

/**
 * The result card's footer: what was produced, and where it can go next.
 * Keeping it in one composable stops each tool inventing its own wording for the
 * same thing.
 */
@Composable
fun ResultActions(
    uri: Uri,
    name: String,
    fromTool: String,
    mime: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        SendToNextTool(uri = uri, name = name, fromTool = fromTool, mime = mime)
    }
}
