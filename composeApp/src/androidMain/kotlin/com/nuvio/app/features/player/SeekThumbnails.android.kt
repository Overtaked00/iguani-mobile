package com.nuvio.app.features.player

/** The phone/tablet Android build has no seek thumbnails yet (the TV app has its own engine). */
internal actual fun openSeekThumbnailDecoder(source: SeekThumbnailSource): SeekThumbnailDecoder? = null
