package com.nuvio.app.features.home.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage

/**
 * iOS draws collection cards as plain Coil images (decoded at card size, memory + disk cached).
 *
 * It used to download each focus GIF, decode every frame at full resolution, duplicate frames to
 * a common tick and play them in a UIKit `UIImageView` placed inside the LazyRow. With several
 * service cards on Home that meant seconds of decoding, tens of MB of frames, a UIKit interop
 * view per card (which also makes Compose synchronise every frame with UIKit), and cards that
 * sat black: the focus GIFs are TV logo intros that start on a black frame and were meant to
 * play only while a card is focused, which a phone never has. Home now shows the static cover
 * (see [collectionFolderCardImageUrl]); a folder that only has a GIF shows its first frame.
 */
@Composable
internal actual fun CollectionCardRemoteImage(
    imageUrl: String,
    contentDescription: String,
    modifier: Modifier,
    contentScale: ContentScale,
    animateIfPossible: Boolean,
) {
    AsyncImage(
        model = imageUrl,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
    )
}
