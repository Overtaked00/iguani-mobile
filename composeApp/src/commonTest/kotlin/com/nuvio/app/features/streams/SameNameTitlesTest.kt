package com.nuvio.app.features.streams

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.player.refusedAfterFinding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SameNameTitlesTest {
    private val anime = SameNameTitles.Title("One Piece", setOf(1999), episodeMinutes = 25)

    @Test
    fun theAnimePlaysAndNotTheLiveActionShowOfTheSameName() {
        val netflix = file("ONE PIECE 2023 S01E01 ROMANCE DAWN 1080p NF WEB-DL DDP5 1 Atmos H 264-FLUX.mkv", 2.48)
        val noYear = file("One Piece [HDTV 1080p][Cap.101](wolfmax4k.com).mkv", 2.76)
        val right = file("One.Piece.1999.S01E01.720p.x264.Hindi.Japanese.English-VegaMovies", 0.62)
        val fansub = file("[Judas] One Piece - 001 [1080p].mkv", 0.25)
        val seen = SameNameTitles.mark(listOf(netflix, noYear, right, fansub), SameNameTitles.Title("One Piece", setOf(1999)))
        assertEquals(listOf(2, 1, 0, 0), seen.map { it.titleDoubt })
        assertEquals(right.url, SmartBestRank.rank(seen.take(3)).first().url)
        assertEquals(1, SmartBestRank.rank(seen.take(1)).size, "still playable when nothing else is there")
    }

    @Test
    fun aSourceThatMakesUpYearAndLengthIsNotBelieved() {
        val netflix = file("ONE PIECE 2023 S01E01 1080p NF WEB-DL.mkv", 2.48)
        val lying = listOf(
            file("One.Piece.1999.S01E01.1080p.NF.WEB-DL.DUAL.DDP5.1.ATMOS.H.264-VegaMovies.mkv", 2.77),
            file("One.Piece.1999.S01E01.1080p-Movies4u.mkv", 1.66),
            file("One.Piece.1999.S01E01.720p.x264-VegaMovies.mkv", 0.62),
        )
        val right = file("One Piece 001 DVDRip.mkv", 1.79, "Audio: English, Japanese\nLength: 24m")
        val early = SameNameTitles.markAll(listOf(group("A", netflix), group("B", *lying.toTypedArray())), anime)
        assertEquals(listOf(2, 1, 1, 1), early.flatMap { it.streams }.map { it.titleDoubt })
        assertTrue(SameNameTitles.onlyDoubtful(early))
        val all = SameNameTitles.markAll(early + group("C", right), anime)
        assertFalse(SameNameTitles.onlyDoubtful(all))
        assertEquals(right.url, SmartBestRank.rank(all.flatMap { it.streams }).first().url)

        val lengthToo = lying.map { it.copy(description = "Audio: Dual Audio\nLength: 25m · From Netflix") }
        assertTrue(SameNameTitles.onlyDoubtful(SameNameTitles.markAll(listOf(group("B", *lengthToo.toTypedArray())), anime)))
        val hour = file("One.Piece.S01E01.mkv", 1.0, "Length: 1h 4m")
        assertEquals(2, SameNameTitles.mark(listOf(hour), anime).single().titleDoubt)
    }

    @Test
    fun aFilmStillInCinemasDoesNotStartAFake() {
        val fake = file("Werwulf.2026.1080p.WEB.h264-SYNCOPY readme/readme.mkv", 1.86)
        val cam = file("Werwulf 2026 1080p CAMRip H264-CinemaCity.mkv", 4.59)
        assertEquals(0, SmartBestRank.rank(listOf(fake, cam)).size)
        assertEquals(1, SmartBestRank.rank(listOf(fake, file("Read.Me.2022.1080p.WEB-DL.H264.mkv", 3.0))).size)
        assertTrue(SameNameTitles.isFakeLength(231_000, 121))
        assertFalse(SameNameTitles.isFakeLength(231_000, 45))
        assertFalse(SameNameTitles.isFakeLength(231_000, null))
    }

    @Test
    fun aRecutThatNumbersItsPartsFromOneIsNotTheShowsFirstEpisode() {
        val list = listOf(
            file("[A&C] One Piece - 0001 [DVDrip] [Multi-Audio-Subs] [v2] [AAD3EE84].mkv", 1.8, "Audio: English, Japanese, Spanish\nLength: 24m"),
            file("One.Piece.S01E01.Im.Luffy.The.Man.Whos.Gonna.Be.King.of.the.Pirates.REPACK.1080p.CR.WEB-DL.DUAL.DDP2.0.H.264-Kitsune.mkv", 1.47, "Audio: English, Japanese\nSubtitles: English\nLength: 25m"),
            file("ONE.PIECE.S01E01.ROMANCE.DAWN.1080p.NF.WEB-DL.DDP5.1.H.264-VARYG.mkv", 2.78, "Audio: English, Japanese\nLength: 1h 4m"),
            file("One.Piece.Log.Fish-Man.Island.Saga.EP01.The.New.Beginning!.The.Straw.Hats.Reunite!.2160p.B-Global.WEB-DL.JPN.AAC2.0.H.264.MSubs-ToonsHub.mkv", 1.96, "Audio: Japanese\nSubtitles: English\nLength: 23m"),
        )
        val onePiece = SameNameTitles.Title("One Piece", setOf(1999), episodeMinutes = 24)
        val seen = SameNameTitles.mark(list, onePiece)
        assertEquals(listOf(0, 0, 2, 2), seen.map { it.titleDoubt })
        assertEquals(list[1].url, SmartBestRank.rank(seen, SmartBestRank.Target(1, 1, "ja")).first().url)
        assertEquals(listOf(0), SameNameTitles.mark(list.takeLast(1), onePiece).map { it.titleDoubt }, "nothing plainer to go by")

        fun doubts(title: String, vararg names: String) =
            SameNameTitles.mark(names.map { file(it, 1.0, null) }, SameNameTitles.Title(title, setOf(2002))).map { it.titleDoubt }
        assertEquals(listOf(0, 2, 2), doubts("Naruto", "[X] Naruto - 001 [1080p].mkv", "[X] Naruto Shippuden - 001 [1080p].mkv", "Naruto.Shippuden.EP001.mkv"))
        assertEquals(listOf(0, 0, 0, 0, 0), doubts("The Office", "The.Office.S01E01.mkv", "The.Office.US.S01E01.mkv",
            "The.Office.Superfan.Episodes.S01E01.mkv", "The.Office.2002.1x01.mkv", "La Oficina - 01.mkv"))
        assertEquals(listOf(0, 0), doubts("Demon Slayer: Kimetsu no Yaiba", "Demon.Slayer.Kimetsu.no.Yaiba.S01E01.mkv", "[X] Demon Slayer - Kimetsu no Yaiba - 01.mkv"))
    }

    @Test
    fun remakesAreToldApartAndHarmlessYearsAreNotHeldAgainstAFile() {
        fun doubts(title: String, years: Set<Int>, vararg names: String) =
            SameNameTitles.mark(names.map { file(it, 3.0) }, SameNameTitles.Title(title, years)).map { it.titleDoubt }
        assertEquals(listOf(0, 2), doubts("The Lion King", setOf(1994), "The.Lion.King.1994.1080p.mkv", "The.Lion.King.2019.1080p.mkv"))
        assertEquals(listOf(0, 0), doubts("2001: A Space Odyssey", setOf(1968), "2001.A.Space.Odyssey.1968.1080p.mkv", "2001.A.Space.Odyssey.1080p.mkv"))
        assertEquals(listOf(0, 0, 0), doubts("The Simpsons", setOf(1989, 2009),
            "The.Simpsons.2009.S20E10.1080p.mkv", "The Simpsons (1989-2020) S20E10.mkv", "The.Simpsons.S20E10.1920x1080.mkv"))
        assertEquals(listOf(0, 0), doubts("Breaking Bad", setOf(2008, 2010),
            "Breaking.Bad.S03E05.1080p.x265-edge2020.mkv", "BreakingBad_305_descargas2020.mkv"))
        assertEquals(listOf(0), SameNameTitles.mark(listOf(file("Any.2019.mkv", 1.0)), null).map { it.titleDoubt })
    }

    @Test
    fun lengthsAreReadAndCompared() {
        assertEquals(65, SameNameTitles.statedMinutes(file("a", 1.0, "🕒 1h 5m")))
        assertEquals(24, SameNameTitles.statedMinutes(file("a", 1.0, "⏱ 24m")))
        assertNull(SameNameTitles.statedMinutes(file("a", 1.0, "Languages: English")))
        assertFalse(SameNameTitles.isTooLong(44, 22), "a double episode")
        assertTrue(SameNameTitles.isTooLong(65, 25))
        assertFalse(SameNameTitles.isTooLong(65, null))
    }

    @Test
    fun theTitleSearchedTakesItsYearsAndLengthFromItsPage() {
        val meta = MetaDetails(
            id = "tt0388629", type = "series", name = "One Piece", releaseInfo = "1999-", runtime = "24 min",
            videos = listOf(
                MetaVideo(id = "a", title = "1", released = "1999-10-20T00:00:00.000Z", season = 1, episode = 1),
                MetaVideo(id = "b", title = "2", season = 2, episode = 1),
            ),
        )
        assertEquals(SameNameTitles.Title("One Piece", setOf(1999), 24), SameNameTitles.title(meta, 1, 1))
        assertNull(SameNameTitles.title(meta, 2, 1), "a later season without its own date is not judged")
        assertEquals(SameNameTitles.Title("One Piece", setOf(1999)), SameNameTitles.title(meta, null, null))
    }

    @Test
    fun theNextEpisodeDoesNotGoOnWithTheOtherShow() {
        val netflix = file("ONE PIECE 2023 S01E02.mkv", 2.0)
            .copy(titleDoubt = SameNameTitles.OTHER_TITLE, behaviorHints = StreamBehaviorHints(bingeGroup = "netflix"))
        val right = file("One.Piece.1999.S01E02.mkv", 0.5)
        fun next(mode: StreamAutoPlayMode, only: Boolean) = StreamAutoPlaySelector.selectAutoPlayStream(
            streams = listOf(netflix, right), mode = mode, regexPattern = "", source = StreamAutoPlaySource.ALL_SOURCES,
            installedAddonNames = setOf("Addon"), selectedAddons = emptySet(), selectedPlugins = emptySet(),
            preferredBingeGroup = "netflix", preferBingeGroupInSelection = true, bingeGroupOnly = only,
        )
        assertNull(next(StreamAutoPlayMode.SMART_BEST, only = true))
        assertEquals(right, next(StreamAutoPlayMode.SMART_BEST, only = false))
        assertEquals(right, next(StreamAutoPlayMode.FIRST_STREAM, only = false))
    }

    @Test
    fun aRefusedSearchKeepsTheLinksFoundBefore() {
        val link = file("Harry.Potter.S01E02.mkv", 1.0)
        val refusal = StreamItem(
            name = "Rate Limit Exceeded", externalUrl = "https://github.com/Viren070/AIOStreams", addonName = "Addon", addonId = "addon:a",
        )
        assertTrue(refusedAfterFinding(listOf(group("A", link)), listOf(group("A", refusal))))
        assertTrue(refusedAfterFinding(listOf(group("A", link)), emptyList()))
        assertFalse(refusedAfterFinding(listOf(group("A", link)), listOf(group("A", refusal, link))))
        assertFalse(refusedAfterFinding(listOf(group("A", refusal)), listOf(group("A", refusal))))
    }

    private fun group(name: String, vararg streams: StreamItem) =
        AddonStreamGroup(addonName = name, addonId = "addon:$name", streams = streams.toList())

    private fun file(name: String, gb: Double, description: String? = null) = StreamItem(
        title = name, description = description, url = "https://example.com/$name", addonName = "Addon", addonId = "addon:a",
        behaviorHints = StreamBehaviorHints(filename = name, videoSize = (gb * 1024 * 1024 * 1024).toLong()),
    )
}
