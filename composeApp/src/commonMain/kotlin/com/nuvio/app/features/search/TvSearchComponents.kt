package com.nuvio.app.features.search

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.TvLook

/*
 * iGuani: the Android TV app's Search top bar and empty state for wide windows (TV 960x540 dp
 * x 1.333): Discover (compass) and voice (mic) square buttons 75 pt with 16 pt corners, then a
 * wide rounded field "Search movies & series"; "Start Searching / Enter at least 2 characters".
 */

private val TvSearchShape = RoundedCornerShape(16.dp)
private val TvSearchFill = Color(0xFF262626)
private val TvSearchBorder = Color(0xFF3A3A3A)

@Composable
internal fun TvSearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    discoverSelected: Boolean,
    onDiscoverClick: () -> Unit,
    onMicClick: () -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(27.dp),
    ) {
        TvSquareButton(Icons.Filled.Explore, selected = discoverSelected, onClick = onDiscoverClick)
        TvSquareButton(Icons.Filled.Mic, selected = false, onClick = onMicClick)
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(fontSize = 22.sp, color = TvLook.TextPrimary),
            cursorBrush = SolidColor(TvLook.TextPrimary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {}),
            modifier = Modifier
                .weight(1f)
                .height(75.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { onFocusChanged(it.isFocused) },
            decorationBox = { inner ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(75.dp)
                        .clip(TvSearchShape)
                        .background(TvSearchFill)
                        .border(1.dp, TvSearchBorder, TvSearchShape)
                        .padding(start = 22.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Search movies & series",
                                style = TextStyle(fontSize = 22.sp, letterSpacing = 0.3.sp),
                                color = Color(0xFF8E8E8E),
                            )
                        }
                        inner()
                    }
                    if (query.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = TvLook.TextSecondary,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(50))
                                .clickable { onQueryChange("") }
                                .padding(8.dp),
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun TvSquareButton(icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(75.dp)
            .clip(TvSearchShape)
            .background(if (selected) TvLook.FocusRing else Color(0xFF262626))
            .border(1.dp, TvSearchBorder, TvSearchShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) TvLook.OnSecondary else TvLook.TextPrimary,
            modifier = Modifier.size(30.dp),
        )
    }
}

@Composable
internal fun TvSearchEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(top = 160.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = Color(0xFF8A8A8A),
            modifier = Modifier.size(110.dp),
        )
        Spacer(Modifier.height(26.dp))
        Text(
            text = "Start Searching",
            style = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Normal),
            color = TvLook.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Enter at least 2 characters",
            style = TextStyle(fontSize = 20.sp, letterSpacing = 0.3.sp),
            color = TvLook.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}
