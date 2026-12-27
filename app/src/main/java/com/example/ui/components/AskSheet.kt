package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContactSupport
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.AskMessage
import com.example.ai.AskPrompts
import com.example.ai.AskUiState
import kotlin.math.roundToInt

/**
 * "Ask about this video", as the YouTube app's Ask panel (seen on the emulator, December 2026):
 * a sheet below the video (which keeps playing) with a drag handle, the title and a close
 * button; YouTube's three fixed suggestions and three about this video; the conversation (the
 * user's question on the right, "Selected" over a suggestion; the answer under a ✦ with bold,
 * bullet points and times that jump the video); follow-up questions to scroll sideways; "AI can
 * make mistakes" and the "Ask a question..." box at the bottom. YouTube's thumbs rate its AI
 * answers for Google, which the app cannot do, so there are none (the owner's choice).
 */
@Composable
fun AskSheet(
    state: AskUiState,
    onClose: () -> Unit,
    onFixed: (AskPrompts.Fixed) -> Unit,
    onQuestion: (text: String, fromSuggestion: Boolean) -> Unit,
    onSeek: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)
    var dragPx by remember { mutableFloatStateOf(0f) }
    val shownDrag by animateFloatAsState(dragPx, tween(if (dragPx == 0f) 200 else 0), label = "askDrag")
    val closeAfterPx = with(LocalDensity.current) { 96.dp.toPx() }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxSize()
            .offset { IntOffset(0, shownDrag.roundToInt()) }
            // Touches stay on the sheet: the page underneath must not get them.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .testTag("ask_sheet")
    ) {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            // Handle and title: dragging them down far enough closes the sheet, as YouTube's.
            Column(
                modifier = Modifier.pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = { if (dragPx > closeAfterPx) onClose() else dragPx = 0f },
                        onDragCancel = { dragPx = 0f }
                    ) { _, amount -> dragPx = (dragPx + amount).coerceAtLeast(0f) }
                }
            ) {
                Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f))
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
                    // The feature's mark, as on the button under the video; the title stays in the text colour.
                    FlareSparkle(size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Ask about this video",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClose, modifier = Modifier.testTag("ask_close")) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            }

            val list = rememberLazyListState()
            // New text: keep the newest message in view, as YouTube's panel does.
            val lastText = state.messages.lastOrNull()?.let { it.text.length + it.followUps.size + it.error.length } ?: 0
            LaunchedEffect(state.messages.size, lastText) {
                if (state.messages.isNotEmpty()) list.animateScrollToItem(state.messages.size - 1)
            }
            LazyColumn(
                state = list,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (state.needsKey) {
                    item(key = "needs_key") { NeedsKey(onOpenSettings) }
                } else if (state.messages.isEmpty()) {
                    items(AskPrompts.Fixed.entries, key = { "fixed_" + it.name }) { fixed ->
                        SuggestionCard(fixedIcon(fixed), fixed.label) { onFixed(fixed) }
                    }
                    if (state.suggestionsLoading) {
                        items(3, key = { "loading_$it" }) { LoadingCard() }
                    } else {
                        items(state.suggestions, key = { "video_$it" }) { question ->
                            SuggestionCard(Icons.Outlined.ContactSupport, question) { onQuestion(question, true) }
                        }
                    }
                } else {
                    items(state.messages, key = { it.id }) { message ->
                        if (message.fromUser) UserMessage(message)
                        else AnswerMessage(
                            message,
                            canRetry = !state.busy,
                            onSeek = onSeek,
                            onFollowUp = { onQuestion(it, false) },
                            onRetry = {
                                val question = state.messages.lastOrNull { it.fromUser && it.id < message.id }
                                if (question != null) {
                                    val fixed = AskPrompts.Fixed.entries.firstOrNull { it.label == question.text && question.fromSuggestion }
                                    if (fixed != null) onFixed(fixed) else onQuestion(question.text, question.fromSuggestion)
                                }
                            }
                        )
                    }
                }
            }

            if (state.messages.isEmpty() && !state.needsKey) Disclaimer(Modifier.fillMaxWidth().padding(bottom = 6.dp), center = true)
            QuestionBox(enabled = !state.busy && !state.needsKey, onSend = { onQuestion(it, false) })
        }
    }
}

private fun fixedIcon(fixed: AskPrompts.Fixed): ImageVector = when (fixed) {
    AskPrompts.Fixed.SUMMARIZE -> Icons.AutoMirrored.Filled.Notes
    else -> Icons.AutoMirrored.Outlined.Message
}

@Composable
private fun SuggestionCard(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .testTag("ask_suggestion")
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** A suggestion still being written (a soft pulsing card). */
@Composable
private fun LoadingCard() {
    val pulse by rememberInfiniteTransition(label = "askLoading").animateFloat(
        0.35f, 0.75f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "askPulse"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .alpha(pulse)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    )
}

@Composable
private fun UserMessage(message: AskMessage) {
    Column(horizontalAlignment = Alignment.End, modifier = Modifier.fillMaxWidth()) {
        if (message.fromSuggestion) {
            Text("Selected", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            val fixed = AskPrompts.Fixed.entries.firstOrNull { message.fromSuggestion && it.label == message.text }
            if (fixed != null) {
                Icon(fixedIcon(fixed), contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
            }
            Text(message.text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun AnswerMessage(
    message: AskMessage,
    canRetry: Boolean,
    onSeek: (Int) -> Unit,
    onFollowUp: (String) -> Unit,
    onRetry: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().testTag("ask_answer")) {
        FlareSparkle(size = 20.dp)
        Spacer(Modifier.height(8.dp))
        when {
            message.error.isNotEmpty() -> {
                Text(message.error, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                if (canRetry) TextButton(onClick = onRetry) { Text("Try again", modifier = Modifier.flareTint()) }
            }
            message.text.isEmpty() -> LoadingCard()
            else -> {
                val link = MaterialTheme.colorScheme.onSurface
                Text(
                    answerText(message.text, link, onSeek),
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp)
                )
            }
        }
        if (!message.streaming && message.error.isEmpty() && message.text.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Disclaimer()
            if (message.followUps.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(message.followUps) { question ->
                        Text(
                            question,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            modifier = Modifier
                                .widthIn(max = 240.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .clickable { onFollowUp(question) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("ask_follow_up")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Disclaimer(modifier: Modifier = Modifier, center: Boolean = false) {
    Text(
        "AI can make mistakes, so double-check it.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        modifier = modifier
    )
}

@Composable
private fun NeedsKey(onOpenSettings: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(16.dp)
    ) {
        Text("Add your Gemini key", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Ask answers with Google's Gemini, using your own free key. Add it in Settings → Ask.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onOpenSettings, contentPadding = PaddingValues(0.dp)) {
            Text("Open Settings", modifier = Modifier.flareTint())
        }
    }
}

@Composable
private fun QuestionBox(enabled: Boolean, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val send = {
        val q = text.trim()
        if (q.isNotEmpty() && enabled) {
            onSend(q)
            text = ""
            // As in YouTube's panel: the keyboard goes away so the answer can be read.
            focus.clearFocus()
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            if (text.isEmpty()) {
                Text("Ask a question...", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            BasicTextField(
                value = text,
                // A new line (Enter on a hardware keyboard) sends, as the keyboard's send key does.
                onValueChange = {
                    if (it.endsWith("\n")) {
                        text = it.trimEnd()
                        send()
                    } else {
                        text = it
                    }
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("ask_input")
            )
        }
        IconButton(onClick = send, enabled = enabled && text.isNotBlank(), modifier = Modifier.testTag("ask_send")) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
    }
}

/**
 * An answer's Markdown (paragraphs, "- " bullet points, **bold**) with its times, like (2:43-5:31),
 * as links that jump the video ([onSeek] gets the first time's seconds): in [linkColor] (the text
 * colour), medium weight and underlined, so they read as links without an accent colour.
 */
fun answerText(text: String, linkColor: Color, onSeek: (Int) -> Unit): AnnotatedString = buildAnnotatedString {
    // **bold**, a time, or *italic* (models write titles that way though the prompt asks for bold only).
    val inline = Regex("\\*\\*(.+?)\\*\\*|" + AskPrompts.TIME_RANGE.pattern + "|(?<![*\\w])\\*(?![\\s*])(.+?)(?<![\\s*])\\*(?![*\\w])")
    val lines = text.trim().lines()
    var gap = false
    lines.forEach { raw ->
        val bullet = Regex("^(\\s*)[-*•]\\s+").find(raw)
        // A Markdown heading ("## Key points") shows as a bold line.
        val heading = if (bullet == null) Regex("^\\s*#{1,6}\\s+").find(raw) else null
        val line = when {
            bullet != null -> raw.substring(bullet.range.last + 1)
            heading != null -> raw.substring(heading.range.last + 1).trim().removeSurrounding("**")
            else -> raw.trim()
        }
        if (line.isBlank()) {
            gap = length > 0
            return@forEach
        }
        // A blank line in the answer: a small gap, not a whole empty line.
        if (gap) {
            withStyle(ParagraphStyle(lineHeight = 6.sp)) { withStyle(SpanStyle(fontSize = 6.sp)) { append(" ") } }
            gap = false
        }
        // Bullets indented under another (two spaces or a tab per level) keep their level.
        val level = bullet?.groupValues?.get(1)?.let { it.replace("\t", "  ").length / 2 }?.coerceAtMost(2) ?: 0
        val paragraph = if (bullet != null) {
            ParagraphStyle(textIndent = TextIndent(firstLine = (level * 16).sp, restLine = (level * 16 + 14).sp))
        } else ParagraphStyle()
        withStyle(paragraph) {
            if (bullet != null) append(if (level == 0) "•  " else "◦  ")
            if (heading != null) pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
            var at = 0
            for (m in inline.findAll(line)) {
                append(line.substring(at, m.range.first))
                val bold = m.groups[1]?.value
                val italic = m.groups[4]?.value
                if (bold != null) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
                } else if (italic != null) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
                } else {
                    val seconds = AskPrompts.seconds(m.groups[2]?.value.orEmpty())
                    if (seconds == null) append(m.value) else {
                        withLink(LinkAnnotation.Clickable("t$seconds", TextLinkStyles(SpanStyle(color = linkColor, fontWeight = FontWeight.Medium, textDecoration = TextDecoration.Underline))) { onSeek(seconds) }) {
                            append(m.value)
                        }
                    }
                }
                at = m.range.last + 1
            }
            append(line.substring(at))
            if (heading != null) pop()
        }
    }
}
