package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlin.math.roundToInt

@Composable
internal fun rememberPosterCardStyleUiState(): PosterCardStyleUiState {
    PosterCardStyleRepository.ensureLoaded()
    val uiState by PosterCardStyleRepository.uiState.collectAsState()
    // iGuani: bigger posters on iPad / tablet widths. Compact (phone) scale is 1.0,
    // so phones get the stored values unchanged. Settings previews read the
    // repository directly and keep showing the stored size.
    val scale = adaptivePosterScale(currentWindowWidth())
    return remember(uiState, scale) {
        if (scale == 1f) {
            uiState
        } else {
            uiState.copy(
                widthDp = (uiState.widthDp * scale).roundToInt(),
                heightDp = (uiState.heightDp * scale).roundToInt(),
            )
        }
    }
}
