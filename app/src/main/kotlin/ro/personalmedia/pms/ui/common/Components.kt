package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import ro.personalmedia.pms.R
import ro.personalmedia.pms.data.Card

/**
 * A control that shows its focus plainly: an accent ring and a slight enlargement, for the remote,
 * and a ripple-less press for touch. Used for every button-like thing so D-pad focus is never invisible.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FocusBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp),
    container: Color = Pms.SurfaceHigh,
    focusedContainer: Color = Pms.SurfaceTop,
    focusScale: Float = 1.04f,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    enabled: Boolean = true,
    /** Press and hold (a long press of the centre key on a remote). Null leaves a plain button. */
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    var m = modifier
        .scale(if (focused) focusScale else 1f)
        .clip(shape)
        .background(if (focused) focusedContainer else container)
        .border(if (focused) BorderStroke(3.dp, Pms.Accent) else BorderStroke(1.dp, Color.Transparent), shape)
    if (focusRequester != null) m = m.focusRequester(focusRequester)
    Box(
        m.onFocusChanged { if (it.isFocused) onFocused() }
            .combinedClickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun PmsButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    height: Dp = 48.dp,
) {
    FocusBox(
        onClick = onClick, enabled = enabled, focusRequester = focusRequester,
        modifier = modifier.heightIn(min = height),
        shape = RoundedCornerShape(height / 2),
        container = if (primary) Pms.Accent else Pms.SurfaceHigh,
        focusedContainer = if (primary) Pms.AccentHi else Pms.SurfaceTop,
    ) {
        Text(
            text, modifier = Modifier.padding(horizontal = 22.dp),
            color = if (primary) Pms.OnAccent else Pms.TextHi,
            style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusBox(
        onClick = onClick, modifier = modifier.height(36.dp), shape = RoundedCornerShape(18.dp),
        container = if (selected) Pms.Accent else Pms.SurfaceHigh, focusedContainer = if (selected) Pms.AccentHi else Pms.SurfaceTop, focusScale = 1.06f,
    ) {
        Text(text, modifier = Modifier.padding(horizontal = 16.dp), color = if (selected) Pms.OnAccent else Pms.TextHi, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Poster with title, progress and watched state; the same card serves touch and remote. */
@Composable
fun PosterCard(
    card: Card,
    imageUrl: String?,
    width: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    Column(modifier.width(width)) {
        FocusBox(
            onClick = onClick, focusRequester = focusRequester, onFocused = onFocused, onLongClick = onLongClick,
            modifier = Modifier.width(width).height(width * 1.5f), shape = RoundedCornerShape(10.dp), focusScale = 1.06f,
        ) {
            Picture(imageUrl, card.name, Modifier.size(width, width * 1.5f))
            if (card.state == "watched") {
                Box(Modifier.padding(6.dp).align(Alignment.TopEnd).clip(RoundedCornerShape(50)).background(Pms.Bg.copy(alpha = 0.75f)).padding(horizontal = 7.dp, vertical = 3.dp)) {
                    Text("✓", color = Pms.Ok, style = MaterialTheme.typography.labelMedium)
                }
            } else if (card.kind == "show" && (card.remainingEpisodes ?: 0) > 0 && card.state != "unwatched") {
                Box(Modifier.padding(6.dp).align(Alignment.TopEnd).clip(RoundedCornerShape(50)).background(Pms.Bg.copy(alpha = 0.75f)).padding(horizontal = 7.dp, vertical = 3.dp)) {
                    Text(stringResource(R.string.remaining_episodes, card.remainingEpisodes ?: 0), color = Pms.TextHi, style = MaterialTheme.typography.labelMedium)
                }
            }
            val pct = card.percent ?: 0
            if (card.state == "partial" && pct > 0) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Pms.Bg.copy(alpha = 0.7f))) {
                    Box(Modifier.fillMaxWidth(pct / 100f).height(4.dp).background(Pms.Accent))
                }
            }
        }
        Text(
            cardTitle(card), modifier = Modifier.padding(top = 8.dp, start = 2.dp), color = Pms.TextHi,
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val sub = cardSubtitle(card)
        if (sub.isNotEmpty()) Text(sub, modifier = Modifier.padding(start = 2.dp), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

fun cardTitle(c: Card): String = c.name.ifBlank { "—" }

fun cardSubtitle(c: Card): String = when {
    c.kind == "episode" && c.seasonNumber != null && c.episodeNumber != null -> "S%02dE%02d".format(c.seasonNumber, c.episodeNumber)
    c.year != null -> c.year.toString()
    else -> ""
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, color = Pms.TextHi, style = MaterialTheme.typography.titleLarge)
}

@Composable
fun KeyValueRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, color = Pms.TextLow, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(120.dp))
        Text(value, color = Pms.TextHi, style = MaterialTheme.typography.bodyMedium)
    }
}
