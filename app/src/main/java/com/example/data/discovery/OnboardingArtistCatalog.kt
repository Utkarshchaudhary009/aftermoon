package com.example.data.discovery

import android.content.Context
import android.telephony.TelephonyManager
import java.util.Locale
import java.util.TimeZone

enum class OnboardingRegionFilter(val label: String) {
    FOR_YOU("For You"),
    INDIAN("Indian"),
    PUNJABI("Punjabi"),
    SOUTH_INDIAN("Tamil & Telugu"),
    GLOBAL("Global"),
    KPOP("K-Pop"),
    LATIN("Latin"),
    UK("UK"),
    JPOP("J-Pop"),
    AFROBEATS("Afrobeats")
}

/**
 * Curated region-weighted + global multi-genre starter artist catalog for the adaptive
 * full-screen onboarding picker.
 *
 * Detects the device's real country reliably even when system language is set to en_US
 * (checking carrier network ISO -> SIM ISO -> TimeZone ID -> secondary device locales ->
 * default locale) and also supports one-tap regional scene switching.
 */
object OnboardingArtistCatalog {

    private val globalHits: List<String> = listOf(
        "The Weeknd",
        "Taylor Swift",
        "Kendrick Lamar",
        "Billie Eilish",
        "Arctic Monkeys",
        "Frank Ocean",
        "SZA",
        "Coldplay",
        "Drake",
        "Lana Del Rey",
        "Bruno Mars",
        "Tame Impala",
        "Dua Lipa",
        "Travis Scott",
        "Sabrina Carpenter",
        "Radiohead",
        "Post Malone",
        "Cigarettes After Sex",
        "Tyler, The Creator",
        "Olivia Rodrigo",
        "Daft Punk",
        "Harry Styles",
        "Metro Boomin",
        "Kanye West",
        "Ed Sheeran",
        "Imagine Dragons",
        "Hozier",
        "Fred again..",
        "Fleetwood Mac",
        "Pink Floyd",
        "Gorillaz",
        "Joji"
    )

    private val indianPool: List<String> = listOf(
        "Arijit Singh",
        "A.R. Rahman",
        "Pritam",
        "Shreya Ghoshal",
        "Diljit Dosanjh",
        "AP Dhillon",
        "Karan Aujla",
        "Anirudh Ravichander",
        "Atif Aslam",
        "Anuv Jain",
        "Seedhe Maut",
        "Prateek Kuhad",
        "DIVINE",
        "Vishal-Shekhar",
        "Sonu Nigam",
        "KK",
        "Shubh",
        "Sidhu Moose Wala",
        "Talwiinder",
        "Ritviz",
        "Sunidhi Chauhan",
        "Jubin Nautiyal",
        "Darshan Raval",
        "Armaan Malik",
        "Badshah",
        "Mohit Chauhan",
        "Nucleya",
        "King",
        "KR\$NA",
        "Amit Trivedi"
    )

    private val punjabiPool: List<String> = listOf(
        "Diljit Dosanjh",
        "Karan Aujla",
        "AP Dhillon",
        "Sidhu Moose Wala",
        "Shubh",
        "Talwiinder",
        "Arjan Dhillon",
        "B Praak",
        "Guru Randhawa",
        "Amrinder Gill",
        "Harrdy Sandhu",
        "Gurinder Gill",
        "Satinder Sartaaj",
        "PropheC",
        "Bohemia",
        "Prem Dhillon",
        "Jass Manak",
        "Navaan Sandhu",
        "Parmish Verma",
        "Garry Sandhu"
    )

    private val southIndianPool: List<String> = listOf(
        "Anirudh Ravichander",
        "A.R. Rahman",
        "Sid Sriram",
        "Yuvan Shankar Raja",
        "Ilaiyaraaja",
        "Devi Sri Prasad",
        "Thaman S",
        "G.V. Prakash Kumar",
        "Santhosh Narayanan",
        "Harris Jayaraj",
        "Hesham Abdul Wahab",
        "Pradeep Kumar",
        "Karthik",
        "Chinmayi",
        "Shreya Ghoshal",
        "Vijay Antony",
        "S.P. Balasubrahmanyam",
        "Haricharan",
        "K.S. Chithra",
        "Sushin Shyam"
    )

    private val latinPool: List<String> = listOf(
        "Bad Bunny",
        "Feid",
        "KAROL G",
        "Peso Pluma",
        "Rauw Alejandro",
        "J Balvin",
        "Shakira",
        "Rosalía",
        "Bizarrap",
        "Quevedo",
        "Myke Towers",
        "Junior H",
        "Maluma",
        "Duki",
        "Natanael Cano",
        "Fuerza Regida",
        "Mora",
        "Young Miko"
    )

    private val brazilPool: List<String> = listOf(
        "Anitta",
        "Matuê",
        "Henrique & Juliano",
        "Jorge & Mateus",
        "Luísa Sonza",
        "Alok",
        "Gusttavo Lima",
        "MC Ryan SP",
        "Seu Jorge",
        "Marília Mendonça",
        "Luan Santana",
        "Djavan",
        "Veigh",
        "BK'",
        "Djonga",
        "Liniker"
    )

    private val koreaPool: List<String> = listOf(
        "BTS",
        "NewJeans",
        "IU",
        "BLACKPINK",
        "SEVENTEEN",
        "Stray Kids",
        "Jungkook",
        "aespa",
        "LE SSERAFIM",
        "DAY6",
        "TWICE",
        "DEAN",
        "Crush",
        "BIBI",
        "EXO",
        "Red Velvet",
        "IVE",
        "DPR IAN"
    )

    private val japanPool: List<String> = listOf(
        "YOASOBI",
        "Kenshi Yonezu",
        "Fujii Kaze",
        "Ado",
        "Mrs. GREEN APPLE",
        "Vaundy",
        "Official HIGE DANDism",
        "King Gnu",
        "RADWIMPS",
        "Aimyon",
        "Nujabes",
        "Aimer",
        "Creepy Nuts",
        "LiSA",
        "Hikaru Utada",
        "Eve"
    )

    private val ukPool: List<String> = listOf(
        "Central Cee",
        "Stormzy",
        "Dave",
        "Raye",
        "Charli XCX",
        "Oasis",
        "Sam Fender",
        "The 1975",
        "PinkPantheress",
        "Adele",
        "Little Simz",
        "Glass Animals",
        "Fred again..",
        "Arctic Monkeys",
        "Jorja Smith",
        "Cleo Sol"
    )

    private val francePool: List<String> = listOf(
        "Stromae",
        "Angèle",
        "Ninho",
        "Jul",
        "Aya Nakamura",
        "Damso",
        "Orelsan",
        "PNL",
        "Indila",
        "Gims",
        "Zaho de Sagazan",
        "L'Impératrice"
    )

    private val germanyPool: List<String> = listOf(
        "Apache 207",
        "Rammstein",
        "CRO",
        "Nina Chuba",
        "Bonez MC",
        "RAF Camora",
        "AnnenMayKantereit",
        "Ski Aggu",
        "RIN",
        "Kraftklub",
        "Ayliva",
        "Paul Kalkbrenner"
    )

    private val africaPool: List<String> = listOf(
        "Burna Boy",
        "Wizkid",
        "Rema",
        "Tems",
        "Asake",
        "Ayra Starr",
        "Davido",
        "Tyla",
        "Black Coffee",
        "Omah Lay",
        "CKay",
        "Kizz Daniel",
        "Seyi Vibez",
        "Fireboy DML",
        "Victony",
        "Uncle Waffles"
    )

    private val timeZoneToCountry: Map<String, String> = mapOf(
        "Asia/Kolkata" to "IN",
        "Asia/Calcutta" to "IN",
        "IST" to "IN",
        "Asia/Karachi" to "PK",
        "Asia/Dhaka" to "BD",
        "Asia/Kathmandu" to "NP",
        "Asia/Katmandu" to "NP",
        "Asia/Colombo" to "LK",
        "Asia/Seoul" to "KR",
        "Asia/Tokyo" to "JP",
        "Europe/London" to "GB",
        "Europe/Dublin" to "IE",
        "Australia/Sydney" to "AU",
        "Australia/Melbourne" to "AU",
        "Pacific/Auckland" to "NZ",
        "Europe/Paris" to "FR",
        "Europe/Berlin" to "DE",
        "Europe/Vienna" to "AT",
        "Europe/Zurich" to "CH",
        "America/Sao_Paulo" to "BR",
        "America/Fortaleza" to "BR",
        "America/Mexico_City" to "MX",
        "Europe/Madrid" to "ES",
        "America/Bogota" to "CO",
        "America/Argentina/Buenos_Aires" to "AR",
        "America/Santiago" to "CL",
        "America/Lima" to "PE",
        "Africa/Lagos" to "NG",
        "Africa/Johannesburg" to "ZA",
        "Africa/Accra" to "GH",
        "Africa/Nairobi" to "KE"
    )

    private val languageToCountry: Map<String, String> = mapOf(
        "hi" to "IN",
        "ta" to "IN",
        "te" to "IN",
        "pa" to "IN",
        "bn" to "IN",
        "mr" to "IN",
        "gu" to "IN",
        "kn" to "IN",
        "ml" to "IN",
        "ur" to "PK",
        "ko" to "KR",
        "ja" to "JP",
        "pt" to "BR",
        "es" to "MX",
        "fr" to "FR",
        "de" to "DE"
    )

    /**
     * Resolves the user's real region even when Android system language is left on en_US.
     * Priority: Carrier network ISO -> SIM ISO -> TimeZone ID -> secondary locales -> default locale.
     */
    fun resolveDeviceCountryCode(context: Context): String {
        val tm = runCatching {
            context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        }.getOrNull()

        val networkIso = tm?.networkCountryIso?.trim()?.uppercase(Locale.US).orEmpty()
        if (networkIso.length == 2) return networkIso

        val simIso = tm?.simCountryIso?.trim()?.uppercase(Locale.US).orEmpty()
        if (simIso.length == 2) return simIso

        val tzId = TimeZone.getDefault().id
        timeZoneToCountry[tzId]?.let { return it }

        // Check all configured device locales (e.g., en_IN or secondary hi_IN keyboard/language)
        val locales = context.resources.configuration.locales
        for (i in 0 until locales.size()) {
            val loc = locales[i]
            val country = loc.country.trim().uppercase(Locale.US)
            if (country.length == 2 && country != "US") return country
            languageToCountry[loc.language.lowercase(Locale.US)]?.let { return it }
        }

        val defaultLocale = Locale.getDefault()
        languageToCountry[defaultLocale.language.lowercase(Locale.US)]?.let { return it }
        return defaultLocale.country.trim().uppercase(Locale.US)
    }

    private fun regionalPoolForCountry(countryCode: String): List<String> {
        return when (countryCode.trim().uppercase(Locale.US)) {
            "IN", "PK", "BD", "NP", "LK", "BT" -> indianPool
            "KR" -> koreaPool
            "JP" -> japanPool
            "BR" -> brazilPool
            "MX", "ES", "CO", "AR", "CL", "PE", "VE", "EC", "UY", "PY", "PR", "DO" -> latinPool
            "GB", "IE", "AU", "NZ" -> ukPool
            "FR", "BE", "LU" -> francePool
            "DE", "AT", "CH" -> germanyPool
            "NG", "ZA", "GH", "KE", "TZ", "UG" -> africaPool
            // On generic US / emulator / unknown devices, blend international favorites instead of US-only country
            else -> listOf(
                "Arijit Singh",
                "Bad Bunny",
                "A.R. Rahman",
                "BTS",
                "Diljit Dosanjh",
                "Burna Boy",
                "AP Dhillon",
                "Central Cee",
                "YOASOBI",
                "Shreya Ghoshal",
                "NewJeans",
                "Anirudh Ravichander",
                "KAROL G",
                "Karan Aujla",
                "Anuv Jain",
                "Tems"
            )
        }
    }

    /**
     * Builds an ordered starter artist list of [targetCount] unique names.
     * - When [regionFilter] is [OnboardingRegionFilter.FOR_YOU], blends the detected regional
     *   pool (~60%) with global multi-genre hits (~40%) so regional artists are immediately prominent.
     * - When a specific region/scene chip is selected, fills directly from that scene's pool.
     */
    fun buildStarterArtists(
        countryCode: String,
        regionFilter: OnboardingRegionFilter = OnboardingRegionFilter.FOR_YOU,
        targetCount: Int,
        excludeLowercase: Set<String> = emptySet()
    ): List<String> {
        val result = ArrayList<String>(targetCount.coerceAtLeast(12))
        val seen = excludeLowercase.toMutableSet()

        fun addIfNew(name: String) {
            val norm = name.trim().lowercase(Locale.US)
            if (norm.isNotBlank() && seen.add(norm)) {
                result += name.trim()
            }
        }

        when (regionFilter) {
            OnboardingRegionFilter.FOR_YOU -> {
                val regional = regionalPoolForCountry(countryCode)
                var rIdx = 0
                var gIdx = 0
                // 2 regional : 1 global cadence so regional artists stand out clearly on launch
                while (result.size < targetCount && (rIdx < regional.size || gIdx < globalHits.size)) {
                    if (rIdx < regional.size && result.size < targetCount) addIfNew(regional[rIdx++])
                    if (rIdx < regional.size && result.size < targetCount) addIfNew(regional[rIdx++])
                    if (gIdx < globalHits.size && result.size < targetCount) addIfNew(globalHits[gIdx++])
                }
            }
            OnboardingRegionFilter.INDIAN -> indianPool.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.PUNJABI -> punjabiPool.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.SOUTH_INDIAN -> southIndianPool.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.GLOBAL -> globalHits.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.KPOP -> koreaPool.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.LATIN -> latinPool.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.UK -> ukPool.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.JPOP -> japanPool.forEach { if (result.size < targetCount) addIfNew(it) }
            OnboardingRegionFilter.AFROBEATS -> africaPool.forEach { if (result.size < targetCount) addIfNew(it) }
        }

        // Fill any remaining slots on ultra-wide tablets from global + cross-regional pools
        if (result.size < targetCount) {
            val fallbackPools = listOf(
                globalHits,
                indianPool,
                punjabiPool,
                southIndianPool,
                ukPool,
                latinPool,
                koreaPool,
                japanPool,
                africaPool
            )
            for (pool in fallbackPools) {
                for (artist in pool) {
                    if (result.size >= targetCount) break
                    addIfNew(artist)
                }
                if (result.size >= targetCount) break
            }
        }

        return result.take(targetCount)
    }
}
