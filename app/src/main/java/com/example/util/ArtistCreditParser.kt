package com.example.util

/**
 * Splits multi-singer / collaboration artist credits (and optional featured credits inside
 * song titles) into clean, deduplicated individual artist names while preserving well-known
 * duos and bands whose canonical names contain commas or "&".
 */
object ArtistCreditParser {

    /**
     * Canonical artist/group names containing `,`, `&`, `and`, or `+` that must stay intact
     * when tokenizing collaboration credits.
     */
    private val PROTECTED_GROUPS: List<String> = listOf(
        "Earth, Wind & Fire",
        "Crosby, Stills, Nash & Young",
        "Crosby, Stills & Nash",
        "Emerson, Lake & Palmer",
        "Peter, Paul and Mary",
        "Tyler, The Creator",
        "Vishal & Shekhar",
        "Vishal-Shekhar",
        "Simon & Garfunkel",
        "Florence + The Machine",
        "Florence and the Machine",
        "Mumford & Sons",
        "Above & Beyond",
        "Hall & Oates",
        "Daryl Hall & John Oates",
        "Brooks & Dunn",
        "Kool & The Gang",
        "Sly & The Family Stone",
        "Bob Marley & The Wailers",
        "Bob Marley and The Wailers",
        "Nick Cave & The Bad Seeds",
        "Tom Petty and the Heartbreakers",
        "Tom Petty & The Heartbreakers",
        "Huey Lewis and the News",
        "Huey Lewis & The News",
        "Hootie & the Blowfish",
        "Gladys Knight & the Pips",
        "Prince & The Revolution",
        "Bruce Springsteen & The E Street Band",
        "Dan + Shay",
        "Chase & Status",
        "Of Monsters and Men",
        "Coheed and Cambria",
        "A Boogie wit da Hoodie",
        "Rae Sremmurd",
        "Tegan and Sara",
        "Belle and Sebastian",
        "Iron & Wine",
        "Angus & Julia Stone",
        "She & Him",
        "Foster the People",
        "Panic! at the Disco",
        "Portugal. The Man",
        "KC and the Sunshine Band",
        "Siouxsie and the Banshees",
        "Echo & the Bunnymen",
        "Marina and the Diamonds",
        "Noah and the Whale",
        "Edward Sharpe & The Magnetic Zeros",
        "The Mamas & The Papas",
        "Ike & Tina Turner",
        "Sonny & Cher",
        "Sam & Dave",
        "Ashford & Simpson",
        "Captain & Tennille",
        "Salt-N-Pepa",
        "Nadeem-Shravan",
        "Salim-Sulaiman",
        "Sachin-Jigar",
        "Ajay-Atul",
        "Shankar-Ehsaan-Loy",
        "Meet Bros",
        "Meet Bros Anjjan",
        "Jatin-Lalit",
        "Laxmikant-Pyarelal",
        "Kalyanji-Anandji",
        "Sajid-Wajid",
        "Shiv-Hari",
        "Amaal Mallik",
        "Mithoon",
        "B Praak"
    )

    // Matches featured-artist segments inside song titles like "(feat. SZA & Drake)" or "[ft. Shreya Ghoshal]"
    private val TITLE_FEATURED_REGEX = Regex(
        """[\(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^\)\]]+)[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    // Also catches trailing unbracketed "feat. Artist" in titles
    private val TITLE_TRAILING_FEAT_REGEX = Regex(
        """(?:\s+-\s+|\s+)(?:feat\.?|ft\.?|featuring)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )

    // Delimiters between individual artists
    private val ARTIST_SPLIT_REGEX = Regex(
        """\s*(?:,|;|•|\||×|\s+&\s+|\s+and\s+|\s+\+\s+|\s+[xX]\s+|\s*/\s*|\b(?:feat\.?|ft\.?|featuring|with|vs\.?|versus|presents|pres\.?)\b\.?)\s*""",
        RegexOption.IGNORE_CASE
    )

    private val PLACEHOLDER_ARTISTS = setOf(
        "unknown",
        "unknown artist",
        "various",
        "various artists",
        "va",
        "none",
        "n/a"
    )

    /**
     * Parses individual artist names from a track's [artistRaw] credit and optional [titleRaw].
     * Always returns clean, ordered, deduplicated names (lead artist first).
     */
    fun parseArtists(artistRaw: String?, titleRaw: String? = null): List<String> {
        val result = mutableListOf<String>()
        val seenLower = LinkedHashSet<String>()

        fun addIfValid(candidate: String) {
            val cleaned = cleanArtistToken(candidate)
            if (cleaned.isBlank()) return
            val lower = cleaned.lowercase()
            if (lower in PLACEHOLDER_ARTISTS) return
            if (seenLower.add(lower)) {
                result.add(cleaned)
            }
        }

        if (!artistRaw.isNullOrBlank()) {
            extractTokensWithProtection(artistRaw).forEach(::addIfValid)
        }

        if (!titleRaw.isNullOrBlank()) {
            TITLE_FEATURED_REGEX.findAll(titleRaw).forEach { match ->
                val inside = match.groupValues.getOrNull(1).orEmpty()
                extractTokensWithProtection(inside).forEach(::addIfValid)
            }
            if (TITLE_FEATURED_REGEX.containsMatchIn(titleRaw).not()) {
                TITLE_TRAILING_FEAT_REGEX.find(titleRaw)?.let { match ->
                    val trailing = match.groupValues.getOrNull(1).orEmpty()
                        .substringBefore(" (")
                        .substringBefore(" [")
                    extractTokensWithProtection(trailing).forEach(::addIfValid)
                }
            }
        }

        return result
    }

    /**
     * Returns true when a credit resolves to 2 or more distinct singers.
     */
    fun hasMultipleArtists(artistRaw: String?, titleRaw: String? = null): Boolean {
        return parseArtists(artistRaw, titleRaw).size > 1
    }

    private fun extractTokensWithProtection(raw: String): List<String> {
        var working = raw.trim()
        if (working.isBlank()) return emptyList()

        // Temporarily replace protected multi-word group names with opaque placeholders
        // so internal ",", "&", "and", or "+" are never split apart.
        val placeholders = mutableMapOf<String, String>()
        PROTECTED_GROUPS.forEachIndexed { idx, group ->
            val regex = Regex("""(?i)(?<![\p{L}\p{N}])${Regex.escape(group)}(?![\p{L}\p{N}])""")
            if (regex.containsMatchIn(working)) {
                val token = "__PROTECTED_ARTIST_${idx}__"
                working = regex.replace(working) { match ->
                    placeholders[token] = match.value
                    token
                }
            }
        }

        return ARTIST_SPLIT_REGEX.split(working)
            .map { piece ->
                var restored = piece.trim()
                placeholders.forEach { (token, original) ->
                    if (restored.contains(token)) {
                        restored = restored.replace(token, original)
                    }
                }
                restored
            }
            .filter { it.isNotBlank() }
    }

    private fun cleanArtistToken(raw: String): String {
        return raw.trim()
            .trimStart('(', '[', '{', '-', '–', '—', '•', ':', ',', '&', '+')
            .trimEnd(')', ']', '}', '-', '–', '—', '•', ':', ',', '&', '+')
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }
}
