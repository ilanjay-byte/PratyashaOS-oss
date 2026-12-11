package com.agentos.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts

/**
 * Free-text entry point for any tool with a real Layer 2 executor — e.g. "Call 9876543210",
 * "Set an alarm for 7 AM", "Where am I", "Scan this text". Submits on the send icon; the
 * trailing icon swaps to a mic when the field is empty, starting real voice capture.
 */
@Composable
fun IntentBar(
    onSubmit: (String) -> Unit,
    onMicTap: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    /** A sentence start to finish ("Set an alarm for ") — put in the box, cursor at the end. */
    prefill: String? = null,
    onPrefillConsumed: () -> Unit = {},
) {
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue("")) }
    val text = field.text
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    // Sending closes the keyboard (standard behaviour) — left open, it pushed the screen up and
    // hid the "working on it" card while a slow request was processed.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current

    androidx.compose.runtime.LaunchedEffect(prefill) {
        val p = prefill ?: return@LaunchedEffect
        field = androidx.compose.ui.text.input.TextFieldValue(p, androidx.compose.ui.text.TextRange(p.length))
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
        onPrefillConsumed()
    }

    Box(
        modifier
            .padding(horizontal = 16.dp, vertical = 22.dp)
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xDB112240))
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
            .padding(start = 18.dp, end = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.padding(end = 56.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) {
                Text(
                    "What would you like to do?",
                    color = AgentColors.TextMuted,
                    fontFamily = AgentFonts.Body,
                    fontSize = 15.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = field,
                onValueChange = { field = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = AgentColors.TextPrimary,
                    fontFamily = AgentFonts.Body,
                    fontSize = 15.5.sp,
                ),
                cursorBrush = SolidColor(AgentColors.Accent),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(AgentColors.TextMuted.copy(alpha = 0.12f))
                .clickable {
                    if (text.isBlank()) {
                        onMicTap()
                    } else {
                        onSubmit(text)
                        keyboard?.hide()
                        focus.clearFocus()
                        field = androidx.compose.ui.text.input.TextFieldValue("")
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (busy && text.isBlank()) {
                // A request is being processed — the send/mic button says so.
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = AgentColors.Accent, strokeWidth = 2.dp)
            } else if (text.isBlank()) {
                Icon(Icons.Filled.Mic, contentDescription = "Start listening", tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
            } else {
                Icon(Icons.Filled.Send, contentDescription = "Submit", tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
            }
        }
    }
}
