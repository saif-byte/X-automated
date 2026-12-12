package app.xleadfinder

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class DraftException(message: String) : Exception(message)

/**
 * Drafts a reply with Groq or OpenRouter, ported from x_lead_system.py.
 * Runs on a background thread (it blocks on the network).
 */
class Drafter(private val store: Store, private val log: (String) -> Unit) {

    data class Provider(val url: String, val defaultModel: String)

    companion object {
        val PROVIDERS = mapOf(
            "groq" to Provider(
                "https://api.groq.com/openai/v1/chat/completions",
                "openai/gpt-oss-20b",
            ),
            "openrouter" to Provider(
                "https://openrouter.ai/api/v1/chat/completions",
                "meta-llama/llama-3.3-70b-instruct:free",
            ),
        )
        const val FALLBACK_GROQ_MODEL = "openai/gpt-oss-20b"
        const val MAX_REPLY_CHARS = 240   // X allows 280; this leaves room
        const val X_LIMIT = 280

        val SYSTEM_PROMPT = """You write short replies to X posts for a freelance developer.
About the developer: {about_me}

Rules:
- Reply to what the person actually asked. Mention one concrete way you'd help.
- Sound like a real person: plain, friendly, no hype, no emojis, no hashtags.
- Never use em dashes or en dashes. Use commas or full stops instead.
- No links, no "DM me", no price. End with one short question if it fits.
- If the post is not a request for help, write a useful, genuine comment on it instead.
- At most {max_chars} characters. Output only the reply text."""

        fun cleanReply(input: String?): String {
            var text = (input ?: "").trim().trim('"').trim()
            text = text.replace(Regex("""\s*[—–]\s*"""), ", ")  // em/en dashes -> comma
            text = text.replace(Regex(""",\s*,"""), ",")
            text = text.replace(Regex("""\s+"""), " ")
            return text.trim()
        }

        fun trimToSentence(text: String, limit: Int): String {
            if (text.length <= limit) return text
            val cut = text.substring(0, limit)
            val end = maxOf(cut.lastIndexOf(". "), cut.lastIndexOf("? "), cut.lastIndexOf("! "))
            if (end > 40) return cut.substring(0, end + 1)
            val space = cut.lastIndexOf(' ')
            val head = if (space > 0) cut.substring(0, space) else cut.dropLast(1)
            return head.trimEnd(',', ';', ':') + "."
        }
    }

    private var modelOverride: String? = null

    fun draft(postText: String): String {
        val provider = store.provider
        var text = call(provider, "The post:\n$postText")
        // Ask the model to shorten until it fits, then trim at a sentence end.
        var tries = 2
        while (text.length > MAX_REPLY_CHARS && tries > 0) {
            tries--
            text = call(
                provider,
                "Shorten this reply to under $MAX_REPLY_CHARS characters, same meaning, " +
                    "no dashes. Output only the reply:\n$text",
            )
        }
        return trimToSentence(text, minOf(MAX_REPLY_CHARS, X_LIMIT))
    }

    private fun call(provider: String, userContent: String): String {
        val key = store.apiKey(provider)
        if (key.isBlank()) throw DraftException("No $provider API key. Add it in Settings.")
        val model = if (provider == "groq") modelOverride ?: store.model(provider) else store.model(provider)

        val body = JSONObject()
            .put("model", model)
            .put(
                "messages", JSONArray()
                    .put(
                        JSONObject().put("role", "system").put(
                            "content",
                            store.systemPrompt.replace("{about_me}", store.aboutMe)
                                .replace("{max_chars}", MAX_REPLY_CHARS.toString()),
                        ),
                    )
                    .put(JSONObject().put("role", "user").put("content", userContent)),
            )
            .put("temperature", 0.7)
            .put("max_tokens", 800)
        if (model.contains("gpt-oss")) body.put("reasoning_effort", "low")  // keep it quick

        for (attempt in 0 until 4) {
            val (code, response) = try {
                post(PROVIDERS.getValue(provider).url, key, body.toString())
            } catch (e: IOException) {
                if (attempt < 3) {
                    log("Network problem, trying again...")
                    Thread.sleep(5_000L)
                    continue
                }
                throw DraftException("Couldn't reach $provider: ${e.message}")
            }
            if (code in 200..299) {
                val content = try {
                    JSONObject(response).getJSONArray("choices").getJSONObject(0)
                        .getJSONObject("message").optString("content", "")
                } catch (e: Exception) {
                    throw DraftException("$provider sent an answer the app couldn't read.")
                }
                return cleanReply(content)
            }
            if (code == 429 && attempt < 3) {  // free-tier rate limit
                val wait = 10 * (attempt + 1)
                log("Rate limited by $provider, waiting ${wait}s...")
                Thread.sleep(wait * 1000L)
                continue
            }
            if (code == 404 && provider == "groq" && model != FALLBACK_GROQ_MODEL) {
                log("Model $model not available, switching to $FALLBACK_GROQ_MODEL")
                modelOverride = FALLBACK_GROQ_MODEL
                return call(provider, userContent)
            }
            throw DraftException("$provider error $code: ${response.take(300)}")
        }
        return ""
    }

    /** Model names the provider offers, for the picker in Settings. Blocks on the network. */
    fun listModels(provider: String, key: String): List<String> {
        val url = if (provider == "groq") "https://api.groq.com/openai/v1/models"
        else "https://openrouter.ai/api/v1/models"
        if (provider == "groq" && key.isBlank()) throw DraftException("Enter your Groq API key first.")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            if (key.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${key.trim()}")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw DraftException("$provider said $code: ${text.take(200)}")
            val data = JSONObject(text).getJSONArray("data")
            val ids = (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf { id -> id.isNotBlank() } }
            // Free OpenRouter models first, then by name.
            return ids.distinct().sortedWith(compareBy<String>({ !it.endsWith(":free") }, { it }))
        } catch (e: IOException) {
            throw DraftException("Couldn't reach $provider: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    private fun post(url: String, key: String, json: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", "lead-reply-drafter")
            conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return code to text
        } finally {
            conn.disconnect()
        }
    }
}
