package com.nuvio.app.features.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.TvLook

/*
 * iGuani: Library in the Android TV app's look (wide windows). Sizes are the TV's 1280x720
 * screenshot in points: title 32 sp bold with the source ("LOCAL") letter-spaced on the right,
 * Saved / Cloud pills 54 tall, Type + Sort fields side by side and Watched full width (78 tall,
 * #222 with a #333 hairline), and the bookmark empty state.
 */

private val TvFieldShape = RoundedCornerShape(18.dp)
private val TvFieldColor = Color(0xFF222222)
private val TvFieldBorder = Color(0xFF333333)

@Composable
internal fun TvLibraryHeader(title: String, sourceLabel: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold),
            color = TvLook.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = sourceLabel.uppercase(),
            style = TextStyle(fontSize = 19.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Medium),
            color = Color(0xFF8A8A8A),
        )
    }
}

@Composable
internal fun TvLibraryChips(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .height(54.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) Color(0xFF252525) else Color(0xFF121416))
                    .clickable { onSelected(index) }
                    .padding(horizontal = 23.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium),
                    color = if (selected) TvLook.TextPrimary else TvLook.TextSecondary,
                )
            }
        }
    }
}

internal data class TvFieldOption(val key: String, val label: String)

@Composable
internal fun TvLibraryField(
    caption: String,
    value: String,
    options: List<TvFieldOption>,
    selectedKey: String,
    onSelected: (TvFieldOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(78.dp)
                .clip(TvFieldShape)
                .background(TvFieldColor)
                .border(1.dp, TvFieldBorder, TvFieldShape)
                .clickable(enabled = options.size > 1) { expanded = true }
                .padding(start = 19.dp, end = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = caption, style = TextStyle(fontSize = 14.sp), color = Color(0xFF9A9A9A))
                Text(
                    text = value,
                    style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium),
                    color = TvLook.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = TvLook.TextSecondary,
                modifier = Modifier.size(28.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = Color(0xFF222222),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.label,
                            color = if (option.key == selectedKey) TvLook.TextPrimary else TvLook.TextSecondary,
                            fontWeight = if (option.key == selectedKey) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelected(option)
                    },
                )
            }
        }
    }
}

@Composable
internal fun TvLibraryEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(top = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Outlined.BookmarkBorder,
            contentDescription = null,
            tint = Color(0xFF8A8A8A),
            modifier = Modifier.size(104.dp),
        )
        Spacer(Modifier.height(34.dp))
        Text(
            text = "No items to display",
            style = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Normal),
            color = TvLook.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Change your filters or start saving your favorites to see them here",
            style = TextStyle(fontSize = 20.sp, letterSpacing = 0.3.sp),
            color = TvLook.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

internal fun tvLibrarySortLabel(option: LibrarySortOption): String = when (option) {
    LibrarySortOption.DEFAULT -> "Default"
    LibrarySortOption.ADDED_DESC -> "Added ↓"
    LibrarySortOption.ADDED_ASC -> "Added ↑"
    LibrarySortOption.RELEASED_DESC -> "Released ↓"
    LibrarySortOption.RELEASED_ASC -> "Released ↑"
    LibrarySortOption.TITLE_ASC -> "Title ↑"
    LibrarySortOption.TITLE_DESC -> "Title ↓"
}

internal fun tvLibraryWatchedLabel(filter: LibraryWatchedFilter): String =
    filter.name.lowercase().replaceFirstChar(Char::uppercase)

internal fun tvLibraryTypeLabel(type: String?): String = when (type?.lowercase()) {
    null, "" -> "All"
    "movie" -> "Movies"
    "series", "tv" -> "Series"
    else -> type.replaceFirstChar(Char::uppercase)
}
