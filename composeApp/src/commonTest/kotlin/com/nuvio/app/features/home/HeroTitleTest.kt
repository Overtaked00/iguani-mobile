package com.nuvio.app.features.home

import kotlin.test.Test
import kotlin.test.assertEquals

class HeroTitleTest {
    @Test
    fun `release and file names become the show title`() {
        assertEquals("The Circle US", cleanDisplayTitle("www.UIndex.org    -    The.Circle.US.S08E01.1080p.WEB.h264-EDITH"))
        assertEquals("The Circle US", cleanDisplayTitle("www.UIndex.org - The Circle US S08E01 720p"))
        assertEquals("Jujutsu Kaisen", cleanDisplayTitle("Jujutsu Kaisen S01 1080p Dual Audio"))
        assertEquals("Movie Name", cleanDisplayTitle("Movie.Name.2019.1080p.BluRay.x264"))
        assertEquals("Show Name", cleanDisplayTitle("[TGx.org] Show Name S01 COMPLETE"))
        assertEquals("Black Clover", cleanDisplayTitle("[UQW] Black Clover S01 1080p Dual Audio"))
    }

    @Test
    fun `ordinary titles are left alone`() {
        listOf(
            "The Circle",
            "Blade Runner 2049",
            "1917",
            "Mr. Robot",
            "Dune: Part Two",
            "9-1-1",
            "S.W.A.T.",
            "Spider-Man: Across the Spider-Verse",
        ).forEach { title -> assertEquals(title, cleanDisplayTitle(title)) }
    }
}
