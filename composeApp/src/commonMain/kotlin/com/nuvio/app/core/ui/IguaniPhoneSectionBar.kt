package com.nuvio.app.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * iGuani, phone (narrow) layout: the TV sidebar's extra pages (Live TV, Sports, Calendar) have no tab on a
 * phone, so a row of pills under the status bar reaches them, like the category pills at the top of the
 * Netflix / Max iPhone apps. Home shows it over its hero; an open page shows it with that page selected,
 * and "Home" (or any bottom tab) goes back.
 *
 * Pill look = the TV's chips (white fill when selected, dark glass otherwise).
 */
internal enum class IguaniPhoneSection(val label: String, val icon: ImageVector?) {
    Home("Home", null),
    LiveTv("Live TV", Icons.Filled.LiveTv),
    Sports("Sports", Icons.Filled.EmojiEvents),
    Calendar("Calendar", Icons.Filled.CalendarMonth),
}

/**
 * True once Home has scrolled its hero away: the pill row then gets a solid backdrop so poster titles and
 * the status bar never show through it (Netflix / Max do the same with a blurred bar).
 */
internal object IguaniHomeScroll {
    val scrolledPastHero = androidx.compose.runtime.mutableStateOf(false)
}

/** Height of the pill row below the status bar; pages under it pad their top by this much. */
internal val IguaniPhoneSectionBarHeight: Dp = 48.dp

/** The status bar plus the pill row. */
@Composable
internal fun iguaniPhoneSectionBarTotalHeight(): Dp =
    WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + IguaniPhoneSectionBarHeight

@Composable
internal fun IguaniPhoneSectionBar(
    selected: IguaniPhoneSection,
    onSelect: (IguaniPhoneSection) -> Unit,
    /** Over Home's hero: a fading scrim. Over a page: that page's solid background. */
    solidBackground: Color?,
    modifier: Modifier = Modifier,
    /** 0 over the hero, 1 once Home has scrolled past it (fades in a solid backdrop). */
    scrolledFraction: () -> Float = { 0f },
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val background = if (solidBackground != null) {
        Modifier.background(solidBackground)
    } else {
        Modifier
            .drawBehind { drawRect(Color(0xFF0B0B0D).copy(alpha = 0.96f * scrolledFraction())) }
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.72f),
                    0.65f to Color.Black.copy(alpha = 0.38f),
                    1f to Color.Transparent,
                ),
            )
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(background)
            .padding(top = statusTop),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IguaniPhoneSectionBarHeight)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IguaniPhoneSection.entries.forEach { section ->
                SectionPill(section, section == selected) { onSelect(section) }
            }
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
private fun SectionPill(section: IguaniPhoneSection, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val content = if (selected) Color(0xFF0C0C10) else Color.White
    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 34.dp)
            .clip(shape)
            .background(if (selected) Color.White else Color(0x8C1C1E26))
            .then(if (selected) Modifier else Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), shape))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (section.icon != null) {
            Icon(section.icon, contentDescription = null, tint = content, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(section.label, color = content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
