package app.xleadfinder

import org.json.JSONObject

data class Lead(
    val url: String,
    val id: String,
    val handle: String,
    val name: String,
    val postedUtc: String,
    val ageMin: Long,
    val replies: Int,
    val reposts: Int,
    val likes: Int,
    val text: String,
    var query: String = "",
    var location: String = "",
    var reply: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("url", url).put("id", id).put("handle", handle).put("name", name)
        .put("posted_utc", postedUtc).put("age_min", ageMin)
        .put("replies", replies).put("reposts", reposts).put("likes", likes)
        .put("text", text).put("query", query).put("location", location).put("reply", reply)

    companion object {
        private val STATUS_ID = Regex("""/status/(\d+)""")

        fun idFromUrl(url: String): String = STATUS_ID.find(url)?.groupValues?.get(1) ?: ""

        fun handleFromUrl(url: String): String {
            val marker = listOf("x.com/", "twitter.com/").firstOrNull { url.contains(it) } ?: return ""
            return url.substringAfter(marker).substringBefore("/")
        }

        fun fromJson(o: JSONObject) = Lead(
            url = o.optString("url"),
            id = o.optString("id"),
            handle = o.optString("handle"),
            name = o.optString("name"),
            postedUtc = o.optString("posted_utc"),
            ageMin = o.optLong("age_min"),
            replies = o.optInt("replies"),
            reposts = o.optInt("reposts"),
            likes = o.optInt("likes"),
            text = o.optString("text"),
            query = o.optString("query"),
            location = o.optString("location"),
            reply = o.optString("reply"),
        )
    }
}
