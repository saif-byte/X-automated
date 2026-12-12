package app.xleadfinder

/** Search and filter settings, ported from x_lead_system.py (CONFIG). */
object Config {
    val DEFAULT_QUERIES = listOf(
        "(\"need a developer\" OR \"looking for a developer\" OR \"hire a developer\") lang:en -filter:replies -filter:retweets",
        "(\"need a website\" OR \"build my website\" OR \"website for my business\") lang:en -filter:replies -filter:retweets",
        "(\"need a scraper\" OR \"scrape data\" OR \"automate this\" OR \"need automation\") lang:en -filter:replies -filter:retweets",
        "(\"looking for a freelancer\" OR \"recommend a developer\") lang:en -filter:replies -filter:retweets",
    )

    const val MAX_AGE_MINUTES = 1440      // posted in the last 24 hours
    const val MAX_REPLIES = 10            // skip posts that already have lots of answers
    const val MIN_LIKES = 0
    val MUST_INCLUDE_ANY: List<String> = emptyList()

    // Drops people selling services, job boards, spam.
    val EXCLUDE_WORDS = listOf(
        "i will", "dm me for", "hire me", "my services", "we offer",
        "available for work", "open for work", "#hiring", "job alert",
        "apply now", "giveaway", "crypto", "airdrop",
    )
    val EXCLUDE_HANDLES: List<String> = emptyList()

    // Skip leads in India and Africa, going by what the author states on their
    // profile. Editable in Settings; these are the defaults.
    val DEFAULT_EXCLUDE_LOCATIONS = listOf(
        // India
        "india", "bharat", "mumbai", "delhi", "new delhi", "bangalore", "bengaluru",
        "hyderabad", "chennai", "kolkata", "pune", "ahmedabad", "jaipur",
        "noida", "gurgaon", "gurugram", "lucknow", "kochi", "indore",
        "chandigarh", "kerala", "maharashtra", "tamil nadu", "karnataka",
        "gujarat", "punjab, in", "telangana", "uttar pradesh", "🇮🇳",
        // Africa: the continent and its countries
        "africa", "algeria", "angola", "benin", "botswana", "burkina faso", "burundi",
        "cabo verde", "cape verde", "cameroon", "central african republic", "chad",
        "comoros", "congo", "drc", "djibouti", "egypt", "equatorial guinea", "eritrea",
        "eswatini", "swaziland", "ethiopia", "gabon", "gambia", "ghana", "guinea",
        "guinea-bissau", "ivory coast", "côte d'ivoire", "cote d'ivoire", "kenya",
        "lesotho", "liberia", "libya", "madagascar", "malawi", "mali", "mauritania",
        "mauritius", "morocco", "mozambique", "namibia", "niger", "nigeria", "naija",
        "rwanda", "são tomé", "sao tome", "senegal", "seychelles", "sierra leone",
        "somalia", "south africa", "south sudan", "sudan", "tanzania", "togo",
        "tunisia", "uganda", "zambia", "zimbabwe",
        // Large African cities people often list instead of the country
        "lagos", "abuja", "ibadan", "port harcourt", "kano", "enugu", "benin city",
        "accra", "kumasi", "nairobi", "mombasa", "kisumu", "kampala", "kigali",
        "dar es salaam", "addis ababa", "johannesburg", "joburg", "cape town",
        "durban", "pretoria", "cairo", "casablanca", "rabat", "marrakech", "tunis",
        "algiers", "dakar", "abidjan", "harare", "lusaka", "luanda", "kinshasa",
        "maputo", "gaborone", "windhoek", "lilongwe", "freetown", "monrovia",
        "douala", "yaoundé", "yaounde", "khartoum", "mogadishu",
        // Flags
        "🇳🇬", "🇬🇭", "🇰🇪", "🇿🇦", "🇪🇬", "🇺🇬", "🇹🇿", "🇪🇹", "🇷🇼", "🇨🇲",
        "🇲🇦", "🇸🇳", "🇿🇼", "🇿🇲", "🇨🇮", "🇩🇿", "🇹🇳", "🇦🇴", "🇨🇩", "🇧🇼",
    )

    // Money and phone markers in the post itself.
    val DEFAULT_EXCLUDE_POST_MARKERS = listOf(
        "₹", "inr", "lakh", "crore", "+91",                       // India
        "₦", "naira", "+234", "cedi", "cedis", "+233", "ksh",     // Nigeria, Ghana, Kenya
        "+254", "+256", "+255", "+250", "+237",                  // Kenya, Uganda, Tanzania, Rwanda, Cameroon
    )

    const val CHECK_PROFILE_LOCATION = true
    const val SCROLLS_PER_QUERY = 20

    /** Hard upper limit on replies sent in one day. The setting can only go lower. */
    const val HARD_DAILY_CAP = 20

    /** Minutes to wait for you to tap Reply before moving on. */
    const val SEND_TIMEOUT_MINUTES = 10

    fun keep(lead: Lead, postMarkers: List<String>): Boolean {
        if (lead.ageMin > MAX_AGE_MINUTES) return false
        if (lead.replies > MAX_REPLIES || lead.likes < MIN_LIKES) return false
        val low = lead.text.lowercase()
        if (EXCLUDE_WORDS.any { low.contains(it) }) return false
        if (EXCLUDE_HANDLES.any { it.equals(lead.handle, ignoreCase = true) }) return false
        if (matchesAny(lead.text, postMarkers)) return false
        if (MUST_INCLUDE_ANY.isNotEmpty() && MUST_INCLUDE_ANY.none { low.contains(it.lowercase()) }) return false
        return true
    }

    fun locationExcluded(location: String, list: List<String>): Boolean = matchesAny(location, list)

    /**
     * True if the text holds any of the terms. Plain words match as whole words,
     * so "mali" doesn't catch "Malibu" and "chad" doesn't catch "Chadwick".
     * Terms with symbols, digits or emoji match anywhere.
     */
    fun matchesAny(text: String, terms: List<String>): Boolean {
        if (text.isBlank()) return false
        val low = text.lowercase()
        return terms.any { raw ->
            val t = raw.trim().lowercase()
            when {
                t.isEmpty() -> false
                t.all { it.isLetter() || it == ' ' || it == '-' || it == '\'' || it == ',' || it == '.' } ->
                    Regex("(?<![\\p{L}])" + Regex.escape(t) + "(?![\\p{L}])").containsMatchIn(low)
                else -> low.contains(t)
            }
        }
    }

    /** '12', '1.2K', '3M' -> Int */
    fun parseCount(text: String?): Int {
        if (text.isNullOrBlank()) return 0
        val m = Regex("""([\d.]+)\s*([KkMm]?)""").find(text.trim().replace(",", "")) ?: return 0
        val n = m.groupValues[1].toDoubleOrNull() ?: return 0
        val mult = when (m.groupValues[2].lowercase()) {
            "k" -> 1_000
            "m" -> 1_000_000
            else -> 1
        }
        return (n * mult).toInt()
    }
}
