package app.xleadfinder

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Settings: which AI provider drafts the replies, its API key (kept on this
 * phone only) and model, the system prompt, the about line, the daily cap and
 * the X searches.
 */
class SettingsActivity : Activity() {

    private lateinit var store: Store
    private var pad = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        pad = (16 * resources.displayMetrics.density).toInt()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad * 2)
        }

        fun title(text: String) = col.addView(TextView(this).apply {
            this.text = text
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#1D9BF0"))
            setPadding(0, pad * 3 / 2, 0, pad / 4)
        })

        fun heading(text: String, into: LinearLayout = col) = into.addView(TextView(this).apply {
            this.text = text
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F1419"))
            setPadding(0, pad * 3 / 4, 0, 0)
        })

        fun note(text: String, into: LinearLayout = col) = into.addView(TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(Color.parseColor("#536471"))
        })

        fun field(
            value: String,
            into: LinearLayout = col,
            secret: Boolean = false,
            multiLine: Boolean = false,
            hint: String? = null,
        ) = EditText(this).apply {
            setText(value)
            this.hint = hint
            inputType = when {
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                multiLine -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            isSingleLine = !multiLine
            if (multiLine) minLines = 3
            into.addView(this)
        }

        fun button(label: String, into: LinearLayout = col, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = pad / 4 }
            into.addView(this)
        }

        // ------------------------------------------------------------ AI provider
        title("AI provider")
        note("The app drafts replies with the provider you pick here.")
        val providers = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val groqRadio = RadioButton(this).apply { text = "Groq"; id = View.generateViewId() }
        val orRadio = RadioButton(this).apply { text = "OpenRouter"; id = View.generateViewId() }
        providers.addView(groqRadio)
        providers.addView(orRadio)
        col.addView(providers)

        fun providerSection(provider: String, label: String): Triple<LinearLayout, EditText, EditText> {
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            heading("$label API key", box)
            val key = field(store.apiKey(provider), box, secret = true, hint = "Paste your $label API key")
            val show = CheckBox(this).apply {
                text = "Show key"
                setOnCheckedChangeListener { _, on ->
                    key.inputType = InputType.TYPE_CLASS_TEXT or
                        (if (on) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD)
                    key.setSelection(key.text.length)
                }
            }
            box.addView(show)
            heading("$label model", box)
            val model = field(store.model(provider), box, hint = Drafter.PROVIDERS.getValue(provider).defaultModel)
            button("Choose from $label's models", box) { pickModel(provider, label, key.text.toString(), model) }
            note("Default: ${Drafter.PROVIDERS.getValue(provider).defaultModel}", box)
            col.addView(box)
            return Triple(box, key, model)
        }

        val (groqBox, groqKey, groqModel) = providerSection("groq", "Groq")
        val (orBox, orKey, orModel) = providerSection("openrouter", "OpenRouter")
        note("Keys are saved only on this phone.")

        fun showProvider(isGroq: Boolean) {
            groqBox.visibility = if (isGroq) View.VISIBLE else View.GONE
            orBox.visibility = if (isGroq) View.GONE else View.VISIBLE
        }
        providers.setOnCheckedChangeListener { _, checked -> showProvider(checked == groqRadio.id) }
        val startGroq = store.provider != "openrouter"
        providers.check(if (startGroq) groqRadio.id else orRadio.id)
        showProvider(startGroq)

        // ------------------------------------------------------------ prompt
        title("System prompt")
        note("The instructions the AI follows for every reply. {about_me} is replaced with the line below, {max_chars} with 240.")
        val prompt = field(store.systemPrompt, multiLine = true).apply {
            textSize = 13f
            minLines = 8
        }
        button("Reset prompt to the default") { prompt.setText(Drafter.SYSTEM_PROMPT) }

        heading("About you")
        val about = field(store.aboutMe, multiLine = true)

        // ------------------------------------------------------------ run settings
        title("Daily run")
        heading("Your X username")
        val myHandle = field(store.myHandle, hint = "Found automatically when you sign in")
        note("Used to skip posts you've already replied to, in the app or anywhere else on X.")

        heading("Replies per day (1 to ${Config.HARD_DAILY_CAP})")
        val cap = field(store.dailyCap.toString()).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        note("Only replies you actually send count. Skips don't.")

        heading("X searches (one per line)")
        val queries = field(store.queries.joinToString("\n"), multiLine = true).apply { textSize = 12f }
        button("Reset searches to the defaults") { queries.setText(Config.DEFAULT_QUERIES.joinToString("\n")) }

        heading("Skip authors located in (one per line)")
        note("Checked against the location on their X profile. Whole words, so \"mali\" won't catch \"Malibu\". Covers India and every African country by default.")
        val places = field(store.excludeLocations.joinToString("\n"), multiLine = true).apply {
            textSize = 12f
            minLines = 5
            maxLines = 10
        }
        button("Reset locations to the defaults") { places.setText(Config.DEFAULT_EXCLUDE_LOCATIONS.joinToString("\n")) }

        heading("Skip posts that contain (one per line)")
        note("Money signs and phone codes, like ₹, ₦ or +234.")
        val markers = field(store.excludePostMarkers.joinToString("\n"), multiLine = true).apply { textSize = 12f }
        button("Reset these to the defaults") { markers.setText(Config.DEFAULT_EXCLUDE_POST_MARKERS.joinToString("\n")) }

        val autoStart = CheckBox(this).apply {
            text = "Start by itself when I open the app"
            isChecked = store.autoStart
        }
        col.addView(autoStart)

        // ------------------------------------------------------------ save and tools
        val save = button("Save") {
            store.provider = if (providers.checkedRadioButtonId == orRadio.id) "openrouter" else "groq"
            store.setApiKey("groq", groqKey.text.toString())
            store.setModel("groq", groqModel.text.toString())
            store.setApiKey("openrouter", orKey.text.toString())
            store.setModel("openrouter", orModel.text.toString())
            store.systemPrompt = prompt.text.toString()
            store.aboutMe = about.text.toString()
            store.dailyCap = cap.text.toString().toIntOrNull() ?: Config.HARD_DAILY_CAP
            store.myHandle = myHandle.text.toString()
            store.queries = queries.text.toString().lines()
            store.excludeLocations = places.text.toString().lines()
            store.excludePostMarkers = markers.text.toString().lines()
            store.autoStart = autoStart.isChecked
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            finish()
        }
        save.setTypeface(save.typeface, Typeface.BOLD)

        title("Other")
        button("Search again today") {
            store.clearLeads()
            Toast.makeText(this, "Today's leads cleared. Tap Start for a new search.", Toast.LENGTH_LONG).show()
        }
        button("Sign out of X in this app") {
            AlertDialog.Builder(this)
                .setMessage("Sign out of X inside this app? You'll need to sign in again next time.")
                .setPositiveButton("Sign out") { _, _ ->
                    CookieManager.getInstance().removeAllCookies(null)
                    store.myHandle = ""
                    CookieManager.getInstance().flush()
                    Toast.makeText(this, "Signed out", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.WHITE)
            fitsSystemWindows = true
            addView(col)
        })
        title = "Settings"
    }

    /** Fetches the provider's model list and fills in the one you tap. */
    private fun pickModel(provider: String, label: String, key: String, target: EditText) {
        Toast.makeText(this, "Getting $label's models...", Toast.LENGTH_SHORT).show()
        Thread {
            val result = try {
                Result.success(Drafter(store) {}.listModels(provider, key))
            } catch (e: Exception) {
                Result.failure<List<String>>(e)
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                result.onSuccess { models ->
                    if (models.isEmpty()) {
                        Toast.makeText(this, "$label returned no models.", Toast.LENGTH_LONG).show()
                        return@onSuccess
                    }
                    AlertDialog.Builder(this)
                        .setTitle("$label models")
                        .setItems(models.toTypedArray()) { _, i -> target.setText(models[i]) }
                        .setNegativeButton("Cancel", null)
                        .show()
                }.onFailure { e ->
                    Toast.makeText(this, e.message ?: "Couldn't get the models.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }
}
