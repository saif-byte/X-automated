package app.xleadfinder

import android.content.Context
import org.json.JSONArray
import java.time.LocalDate

/**
 * Everything the app saves on the phone: settings (API keys stay on the device),
 * posts already handled, replies sent per day and today's leads.
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("x_lead_finder", Context.MODE_PRIVATE)

    // ------------------------------------------------------------ settings
    var provider: String
        get() = prefs.getString("provider", "groq") ?: "groq"
        set(v) = prefs.edit().putString("provider", v).apply()

    fun apiKey(provider: String): String = prefs.getString("${provider}_api_key", "") ?: ""
    fun setApiKey(provider: String, key: String) = prefs.edit().putString("${provider}_api_key", key.trim()).apply()

    fun model(provider: String): String =
        prefs.getString("${provider}_model", null)?.takeIf { it.isNotBlank() }
            ?: Drafter.PROVIDERS.getValue(provider).defaultModel

    fun setModel(provider: String, model: String) = prefs.edit().putString("${provider}_model", model.trim()).apply()

    var aboutMe: String
        get() = prefs.getString("about_me", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_ABOUT_ME
        set(v) = prefs.edit().putString("about_me", v.trim()).apply()

    /** Daily cap you chose, never above the hard cap of 20. */
    var dailyCap: Int
        get() = prefs.getInt("daily_cap", Config.HARD_DAILY_CAP).coerceIn(1, Config.HARD_DAILY_CAP)
        set(v) = prefs.edit().putInt("daily_cap", v.coerceIn(1, Config.HARD_DAILY_CAP)).apply()

    var queries: List<String>
        get() {
            val saved = prefs.getString("queries", null)
            val list = saved?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
            return if (list.isNullOrEmpty()) Config.DEFAULT_QUERIES else list
        }
        set(v) = prefs.edit().putString("queries", v.joinToString("\n")).apply()

    /** The instructions sent to the model. {about_me} and {max_chars} are filled in. */
    var systemPrompt: String
        get() = prefs.getString("system_prompt", null)?.takeIf { it.isNotBlank() } ?: Drafter.SYSTEM_PROMPT
        set(v) {
            val clean = v.trim()
            if (clean.isEmpty() || clean == Drafter.SYSTEM_PROMPT.trim()) prefs.edit().remove("system_prompt").apply()
            else prefs.edit().putString("system_prompt", clean).apply()
        }

    var excludeLocations: List<String>
        get() = listPref("exclude_locations", Config.DEFAULT_EXCLUDE_LOCATIONS)
        set(v) = prefs.edit().putString("exclude_locations", v.joinToString("\n")).apply()

    var excludePostMarkers: List<String>
        get() = listPref("exclude_post_markers", Config.DEFAULT_EXCLUDE_POST_MARKERS)
        set(v) = prefs.edit().putString("exclude_post_markers", v.joinToString("\n")).apply()

    private fun listPref(key: String, default: List<String>): List<String> {
        val saved = prefs.getString(key, null) ?: return default
        return saved.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Your X username without the @. Found automatically, or set in Settings. */
    var myHandle: String
        get() = prefs.getString("my_handle", "") ?: ""
        set(v) = prefs.edit().putString("my_handle", v.trim().removePrefix("@")).apply()

    var autoStart: Boolean
        get() = prefs.getBoolean("auto_start", true)
        set(v) = prefs.edit().putBoolean("auto_start", v).apply()

    // ------------------------------------------------------------ daily cap
    private fun today() = LocalDate.now().toString()

    fun sentToday(): Int = prefs.getInt("sent_${today()}", 0)

    fun capLeft(): Int = (dailyCap - sentToday()).coerceAtLeast(0)

    fun recordSent(lead: Lead) {
        val key = "sent_${today()}"
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
        markHandled(lead)
    }

    // ------------------------------------------------------------ handled posts
    private fun handled(): Set<String> = prefs.getStringSet("handled_ids", emptySet()) ?: emptySet()

    fun isHandled(id: String): Boolean = id.isNotEmpty() && id in handled()

    fun markHandled(lead: Lead) {
        if (lead.id.isEmpty()) return
        val next = HashSet(handled())
        next.add(lead.id)
        prefs.edit().putStringSet("handled_ids", next).apply()
    }

    fun markHandledIds(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val next = HashSet(handled())
        next.addAll(ids.filter { it.isNotEmpty() })
        prefs.edit().putStringSet("handled_ids", next).apply()
    }

    // ------------------------------------------------------------ today's leads
    fun saveLeads(leads: List<Lead>) {
        val arr = JSONArray()
        leads.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("leads_date", today()).putString("leads_json", arr.toString()).apply()
    }

    /** Today's leads that haven't been sent or skipped yet. */
    fun pendingLeads(): List<Lead> {
        if (prefs.getString("leads_date", "") != today()) return emptyList()
        val raw = prefs.getString("leads_json", null) ?: return emptyList()
        val arr = try { JSONArray(raw) } catch (e: Exception) { return emptyList() }
        return (0 until arr.length())
            .map { Lead.fromJson(arr.getJSONObject(it)) }
            .filter { !isHandled(it.id) }
    }

    fun updateLead(lead: Lead) {
        if (prefs.getString("leads_date", "") != today()) return
        val raw = prefs.getString("leads_json", null) ?: return
        val arr = try { JSONArray(raw) } catch (e: Exception) { return }
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).optString("id") == lead.id) arr.put(i, lead.toJson())
        }
        prefs.edit().putString("leads_json", arr.toString()).apply()
    }

    fun clearLeads() = prefs.edit().remove("leads_date").remove("leads_json").apply()

    companion object {
        const val DEFAULT_ABOUT_ME =
            "I'm Saifullah Khan. I provide web development, AI automation and web scraping services."
    }
}
