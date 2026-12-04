package com.nuvio.app.features.home

/**
 * Library / debrid / cloud items often carry the raw torrent or file name as their `name`
 * ("www.UIndex.org    -    The.Circle.US.S08E01.1080p.WEB.h264"). The hero shows the title in
 * huge type, so turn such names into a readable title ("The Circle US"). Ordinary titles
 * ("Blade Runner 2049", "1917", "Mr. Robot") pass through untouched.
 */
internal fun cleanDisplayTitle(raw: String): String {
    val original = raw.trim()
    if (original.isEmpty()) return raw

    // "www.Site.org - Title", "[Site.com] Title"
    var name = original
        .replace(LeadingBracketSiteTag, "")
        .replace(LeadingSitePrefix, "")
        .trim()
    // Only drop a "[Group]" tag when the rest looks like a release name, so "[REC] 2" stays.
    if (StrongReleaseMarker.containsMatchIn(name)) name = name.replace(LeadingReleaseGroupTag, "").trim()

    val hasStrongMarker = StrongReleaseMarker.containsMatchIn(name)
    val dottedWords = !name.contains(' ') &&
        name.count { it == '.' || it == '_' } >= 2 &&
        DottedWordPair.containsMatchIn(name)
    if (hasStrongMarker || dottedWords) {
        name = name.replace('_', ' ').dotsBetweenWordsToSpaces()
        val cutAt = (StrongReleaseMarker.findAll(name) + YearMarker.findAll(name))
            .map { it.range.first }
            .filter { it > 0 }
            .minOrNull()
        if (cutAt != null) name = name.substring(0, cutAt)
        name = name.trimEnd(' ', '-', '–', '—', '_', '.', '(', '[', ':', '|').trim()
    }

    return name.ifBlank { original }
}

private fun String.dotsBetweenWordsToSpaces(): String {
    if (!contains('.')) return this
    val out = StringBuilder(length)
    for (i in indices) {
        val c = this[i]
        // "The.Circle" -> "The Circle", but keep initialisms like "S.W.A.T.".
        if (
            c == '.' && i > 0 && i < lastIndex &&
            this[i - 1].isLetterOrDigit() && this[i + 1].isLetterOrDigit() &&
            (alnumRun(i - 1, -1) >= 2 || alnumRun(i + 1, 1) >= 2)
        ) {
            out.append(' ')
        } else {
            out.append(c)
        }
    }
    return out.toString()
}

private fun String.alnumRun(start: Int, step: Int): Int {
    var count = 0
    var i = start
    while (i in indices && this[i].isLetterOrDigit()) {
        count++
        i += step
    }
    return count
}

private val DottedWordPair = Regex("""[A-Za-z0-9]{2,}[._][A-Za-z0-9]{2,}""")

private val LeadingBracketSiteTag = Regex("""^\s*\[[^\]]*\.[a-zA-Z]{2,6}[^\]]*\]\s*""")

// Fansub / release-group tags: "[UQW] Black Clover", "[SubsPlease] One Piece - 1100".
private val LeadingReleaseGroupTag = Regex("""^\s*\[[^\]\s]{1,24}\]\s*(?=\S)""")

private val LeadingSitePrefix = Regex(
    """^\s*(?:https?://)?(?:www\.)?[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.(?:org|com|net|to|me|io|cc|tv|ws|info|xyz|se|mx|ag|lol|link|club|site|pw|rs|is|ch|nz|in)\s*[-–—:|]+\s*""",
    RegexOption.IGNORE_CASE,
)

/** Episode, quality, source and codec tags that only appear in release / file names. */
private val StrongReleaseMarker = Regex(
    """[ .\-_(\[](?:S\d{1,2}[ .]?E\d{1,3}|S\d{1,2}(?=[ .\-_]|$)|\d{3,4}p|4K|WEB[ .\-]?(?:DL|Rip)|WEB(?=[ .\-_]|$)|BluRay|BDRip|BRRip|HDTV|HDRip|DVDRip|x26[45]|[Hh]\.?26[45]|HEVC|AMZN|DSNP|HMAX|ATVP|DDP?\d|AAC|REPACK|PROPER|COMPLETE)""",
    RegexOption.IGNORE_CASE,
)

private val YearMarker = Regex("""[ .\-_(\[](?:19|20)\d{2}(?=[ .\-_)\]]|$)""")
