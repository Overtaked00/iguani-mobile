package com.nuvio.app.features.iguani.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.nuvio.app.features.iguani.IguaniTime
import com.nuvio.app.features.iguani.sports.Logo
import com.nuvio.app.features.iguani.sports.SportsGame
import com.nuvio.app.features.iguani.sports.SportsLiveRed

// The TV calendar's "Original" look (NuvioTheme dark + White accent), as on the reference screenshots.
internal object CalColors {
    val Background = Color(0xFF0B0C0E)
    val Card = Color(0xFF1A1B1F)
    val Elevated = Color(0xFF232429)
    val Focus = Color(0xFF2E3036)
    val Accent = Color(0xFFD7DCE2)
    val OnAccent = Color(0xFF15171A)
    val TextPrimary = Color.White
    val TextSecondary = Color(0xFFA3A3A3)
    val TextTertiary = Color(0xFF6B6B6B)
}

internal fun calendarArtScrim(): Brush = Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f))

/** A clickable surface that grows a little and gets a ring on hover (the TV's focus), long press for options. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CalSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    onHover: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    hoverScale: Float = 1.03f,
    onClick: () -> Unit,
    content: @Composable BoxScope.(hovered: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    if (onHover != null) LaunchedEffect(hovered) { if (hovered) onHover() }
    Box(
        modifier
            .graphicsLayer { val s = if (hovered) hoverScale else 1f; scaleX = s; scaleY = s }
            .clip(shape)
            .then(if (hovered) Modifier.border(BorderStroke(2.dp, Color.White), shape) else Modifier)
            .hoverable(interaction)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick),
    ) { content(hovered) }
}

@Composable
internal fun CalPill(text: String, selected: Boolean, fontSize: TextUnit = 14.sp, onClick: () -> Unit) {
    CalSurface(shape = RoundedCornerShape(50), hoverScale = 1.08f, onClick = onClick) { hovered ->
        Text(
            text,
            color = if (selected) CalColors.OnAccent else CalColors.TextPrimary,
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .background(
                    when {
                        selected -> CalColors.Accent
                        hovered -> CalColors.Focus
                        else -> CalColors.Card
                    },
                )
                .padding(horizontal = 18.dp, vertical = 9.dp),
        )
    }
}

@Composable
internal fun CalArt(url: String?, fallback: String?, modifier: Modifier) {
    val pick = url ?: fallback
    Box(modifier.background(CalColors.Card)) {
        if (pick != null) {
            AsyncImage(model = pick, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** The show's logo, or its name when there is none. */
@Composable
internal fun CalLogo(logo: String?, name: String, height: Dp, maxWidth: Dp, fontSize: TextUnit, modifier: Modifier = Modifier) {
    if (logo != null) {
        AsyncImage(
            model = logo, contentDescription = name, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
            modifier = modifier.height(height).widthIn(max = maxWidth),
        )
    } else {
        Text(
            name, color = Color.White, fontSize = fontSize, fontWeight = FontWeight.SemiBold, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = modifier.widthIn(max = maxWidth),
        )
    }
}

@Composable
internal fun CalBadge(text: String, accent: Boolean = false) {
    Text(
        text,
        color = if (accent) CalColors.OnAccent else Color.White,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(6.dp))
            .background(if (accent) CalColors.Accent else Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

/** A title's picture with its time, bell / watched mark, logo and episode code laid over it. */
@Composable
internal fun CalArtTile(item: CalendarItem, bell: Boolean, modifier: Modifier, logoHeight: Dp = 28.dp) {
    Box(modifier) {
        CalArt(item.still ?: item.backdrop, item.poster, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(calendarArtScrim()))
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            item.timeMs?.let { CalBadge(IguaniTime.time(it)) } ?: Spacer(Modifier.width(1.dp))
            when {
                item.watched -> StatusDot(Icons.Default.Check)
                bell -> StatusDot(Icons.Default.Notifications)
                else -> Unit
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CalLogo(item.logo, item.name, logoHeight, 200.dp, 15.sp, Modifier.weight(1f, fill = false))
            Spacer(Modifier.weight(0.01f))
            item.code?.let { CalBadge(it) }
        }
    }
}

@Composable
private fun StatusDot(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.62f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = CalColors.Accent, modifier = Modifier.size(16.dp))
    }
}

/** "Today · 8:30 PM", "Aired Monday, December 1 · 9:00 PM" and the like. */
internal fun calendarWhenLine(item: CalendarItem, today: Long): String {
    val day = when (item.day) {
        today -> "Today"
        today + 1 -> "Tomorrow"
        else -> if (IguaniTime.ymd(item.day).year != IguaniTime.ymd(today).year) IguaniTime.yearDate(item.day) else IguaniTime.longDate(item.day)
    }
    val withTime = item.timeMs?.let { "$day · ${IguaniTime.time(it)}" } ?: day
    return if (item.day < today) "Aired $withTime" else withTime
}

/** "Today · 15:00 · Paramount+ · 51m · ★ 8.4 · Drama", the when part in the accent colour. */
@Composable
internal fun CalMetaLine(item: CalendarItem, today: Long, fontSize: TextUnit) {
    val whenText = calendarWhenLine(item, today)
    val rest = listOfNotNull(item.network, item.runtime, item.rating?.let { "★ $it" }, item.genre)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = CalColors.Accent, fontWeight = FontWeight.SemiBold)) { append(whenText) }
            rest.forEach { append(" · "); append(it) }
        },
        color = CalColors.TextSecondary, fontSize = fontSize, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** A followed team's game: both logos on a light tile, "Lakers vs Rockets", "Wed 7:30 PM · ESPN · 🔔". */
@Composable
internal fun GameReminderCard(game: SportsGame, reminded: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val now = IguaniTime.now()
    val live = game.isLive
    CalSurface(modifier = modifier.width(280.dp).height(72.dp), shape = RoundedCornerShape(12.dp), onClick = onClick) { hovered ->
        Row(
            Modifier.fillMaxSize().background(if (hovered) Color(0xFF2C2F3A) else Color(0xFF1C1E26)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.height(50.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF2F3F5)).padding(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val logos = listOfNotNull(game.away?.logo, game.home?.logo)
                if (logos.isEmpty()) Text("🏆", fontSize = 18.sp) else logos.forEach { Logo(it, 30.dp) }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    FollowedTeamSchedule.titleOf(game), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        if (live) "live now" else game.startMs?.let { IguaniTime.whenText(it, now) },
                        game.network.takeIf { it.isNotBlank() },
                        if (reminded) "🔔" else null,
                    ).joinToString(" · "),
                    color = if (live) Color(0xFFFF5A5F) else Color(0xFFB4B7C3), fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (live) Box(Modifier.size(8.dp).clip(CircleShape).background(SportsLiveRed))
        }
    }
}

/** Long press on a title: Open show, Remind me / Stop reminders, Hide from Calendar (as the TV's options). */
@Composable
internal fun CalendarOptionsDialog(
    item: CalendarItem,
    bell: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onBell: () -> Unit,
    onHide: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF1B1D25))
                .padding(22.dp),
        ) {
            Text(item.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(
                "Calendar options for this title", color = Color(0xFFB4B7C3), fontSize = 14.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
            )
            MenuButton("Open show", onOpen)
            Spacer(Modifier.height(8.dp))
            MenuButton(if (bell) "Stop reminders" else "Remind me about new episodes", onBell)
            Spacer(Modifier.height(8.dp))
            MenuButton("Hide from Calendar", onHide)
        }
    }
}

@Composable
private fun MenuButton(label: String, onClick: () -> Unit) {
    Text(
        label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF2A2D37))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp),
    )
}
