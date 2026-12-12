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

    // Skip leads in India, going by what the author states.
    val EXCLUDE_LOCATIONS = listOf(
        "india", "bharat", "mumbai", "delhi", "bangalore", "bengaluru",
        "hyderabad", "chennai", "kolkata", "pune", "ahmedabad", "jaipur",
        "noida", "gurgaon", "gurugram", "lucknow", "kochi", "indore",
        "chandigarh", "kerala", "maharashtra", "tamil nadu", "karnataka",
        "gujarat", "punjab, in", "telangana", "uttar pradesh",
    )
    val EXCLUDE_POST_MARKERS = listOf("₹", "inr", "lakh", "crore", "+91")

    const val CHECK_PROFILE_LOCATION = true
    const val SCROLLS_PER_QUERY = 20

    /** Hard upper limit on replies sent in one day. The setting can only go lower. */
    const val HARD_DAILY_CAP = 20

    /** Minutes to wait for you to tap Reply before moving on. */
    const val SEND_TIMEOUT_MINUTES = 10

    fun keep(lead: Lead): Boolean {
        if (lead.ageMin > MAX_AGE_MINUTES) return false
        if (lead.replies > MAX_REPLIES || lead.likes < MIN_LIKES) return false
        val low = lead.text.lowercase()
        if (EXCLUDE_WORDS.any { low.contains(it) }) return false
        if (EXCLUDE_HANDLES.any { it.equals(lead.handle, ignoreCase = true) }) return false
        if (EXCLUDE_POST_MARKERS.any { low.contains(it) }) return false
        if (MUST_INCLUDE_ANY.isNotEmpty() && MUST_INCLUDE_ANY.none { low.contains(it.lowercase()) }) return false
        return true
    }

    fun locationExcluded(location: String): Boolean {
        val low = location.lowercase()
        return EXCLUDE_LOCATIONS.any { low.contains(it) }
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
