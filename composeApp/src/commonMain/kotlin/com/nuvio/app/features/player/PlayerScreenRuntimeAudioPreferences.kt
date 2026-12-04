package com.nuvio.app.features.player

internal val PlayerScreenRuntime.contentLanguage: String?
    get() {
        val metadata = listOfNotNull(metaUiState.meta, playerMeta).filter {
            it.id == parentMetaId && it.type == parentMetaType
        }
        return metadata.firstNotNullOfOrNull { normalizeLanguageCode(it.language) }
            ?: normalizeLanguageCode(args.contentLanguage)
            // iGuani: anime without a language in its meta (Kitsu and friends) is Japanese.
            ?: "ja".takeIf {
                isAnimeContent(id = parentMetaId, type = parentMetaType, genres = emptyList(), country = null) ||
                    metadata.any { isAnimeContent(it.id, it.type, it.genres, it.country) }
            }
            ?: metadata.firstNotNullOfOrNull { countryToLanguageCode(it.country) }
    }

/** iGuani: this title is anime (Kitsu/MAL/AniList id, "Anime" genre, or Animation from Japan). */
internal val PlayerScreenRuntime.isAnimeTitle: Boolean
    get() = isAnimeContent(id = parentMetaId, type = parentMetaType, genres = emptyList(), country = null) ||
        listOfNotNull(metaUiState.meta, playerMeta)
            .filter { it.id == parentMetaId && it.type == parentMetaType }
            .any { isAnimeContent(it.id, it.type, it.genres, it.country) }

internal val PlayerScreenRuntime.preferredAudioLanguageTargets: List<String>
    get() = resolvePreferredAudioLanguageTargets(
        // iGuani (as on TV, where the default is "Original"): anime plays in its original Japanese
        // audio unless a specific language was chosen; everything else keeps the device language.
        preferredAudioLanguage = iguaniAnimeAudioPreference(
            preferredAudioLanguage = playerSettingsUiState.preferredAudioLanguage,
            isAnime = isAnimeTitle,
        ),
        secondaryPreferredAudioLanguage = playerSettingsUiState.secondaryPreferredAudioLanguage,
        deviceLanguages = DeviceLanguagePreferences.preferredLanguageCodes(),
        contentOriginalLanguage = contentLanguage,
    )

internal data class AppliedAudioPreferences(
    val controller: PlayerEngineController,
    val languages: List<String>,
    val tracks: List<AudioTrack>,
)

internal fun PlayerScreenRuntime.applyPreferredAudioTrack(targets: List<String>) {
    if (isUserExplicitAudioSelection) return
    val controller = playerController ?: return
    val preferences = AppliedAudioPreferences(
        controller = controller,
        languages = targets,
        tracks = audioTracks.map { it.copy(isSelected = false) },
    )
    if (appliedAudioPreferences != preferences) {
        controller.applyAudioLanguagePreferences(targets)
        appliedAudioPreferences = preferences
        preferredAudioSelectionApplied = false
    } else {
        preferredAudioSelectionApplied = true
    }
}

internal fun PlayerScreenRuntime.restorePersistedAudioPreference(preference: PersistedPlayerTrackPreference) {
    if (audioTracks.isEmpty()) return
    val restoredIndex = findPersistedAudioTrackIndex(audioTracks, preference)
    if (restoredIndex < 0) return
    playerController?.selectAudioTrack(restoredIndex)
    selectedAudioIndex = restoredIndex
    isUserExplicitAudioSelection = true
    preferredAudioSelectionApplied = true
}

internal fun PlayerScreenRuntime.refreshAudioTracksIfChanged() {
    if (playbackSnapshot.isLoading) return
    val controller = playerController ?: return
    if (!preferredAudioSelectionApplied) {
        refreshTracks()
        return
    }
    val tracks = controller.getAudioTracks()
    // The engine caches its track list, so the same instance means nothing changed.
    if (tracks !== audioTracks && tracks != audioTracks) {
        refreshTracks()
    }
}

/** The device-language default becomes "Original" for anime; a chosen language is kept. */
internal fun iguaniAnimeAudioPreference(preferredAudioLanguage: String, isAnime: Boolean): String {
    if (!isAnime) return preferredAudioLanguage
    val normalized = normalizeLanguageCode(preferredAudioLanguage) ?: AudioLanguageOption.DEVICE
    return if (normalized == AudioLanguageOption.DEVICE) AudioLanguageOption.ORIGINAL else preferredAudioLanguage
}

/**
 * iGuani (as on TV, where English subtitles are on by default): when no subtitle language is set and
 * the title plays in its non-English original audio (anime in Japanese), English subtitles come on.
 */
internal fun iguaniOriginalAudioSubtitleTargets(
    preferredSubtitleTargets: List<String>,
    preferredSubtitleLanguage: String?,
    contentOriginalLanguage: String?,
    preferredAudioTargets: List<String>,
): List<String> {
    if (preferredSubtitleTargets.isNotEmpty()) return preferredSubtitleTargets
    if (preferredSubtitleLanguage != null && preferredSubtitleLanguage != SubtitleLanguageOption.NONE) {
        return preferredSubtitleTargets
    }
    val original = contentOriginalLanguage?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        ?: return preferredSubtitleTargets
    if (original == "en" || original.startsWith("en-")) return preferredSubtitleTargets
    val playsOriginal = preferredAudioTargets.firstOrNull()?.equals(original, ignoreCase = true) == true
    return if (playsOriginal) listOf("en") else preferredSubtitleTargets
}
