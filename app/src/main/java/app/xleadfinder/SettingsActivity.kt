package app.xleadfinder

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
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

/** Provider, API keys (kept on this phone only), models, about line, daily cap and searches. */
class SettingsActivity : Activity() {

    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        fun heading(text: String) = col.addView(TextView(this).apply {
            this.text = text
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F1419"))
            setPadding(0, pad, 0, pad / 4)
        })

        fun note(text: String) = col.addView(TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(Color.parseColor("#536471"))
        })

        fun field(value: String, secret: Boolean = false, multiLine: Boolean = false) = EditText(this).apply {
            setText(value)
            inputType = when {
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                multiLine -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (multiLine) {
                minLines = 3
                isSingleLine = false
            } else {
                isSingleLine = true
            }
            col.addView(this)
        }

        heading("Reply drafting")
        val providers = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val groqRadio = RadioButton(this).apply { text = "Groq"; id = 1001 }
        val orRadio = RadioButton(this).apply { text = "OpenRouter"; id = 1002 }
        providers.addView(groqRadio)
        providers.addView(orRadio)
        providers.check(if (store.provider == "openrouter") orRadio.id else groqRadio.id)
        col.addView(providers)

        heading("Groq API key")
        val groqKey = field(store.apiKey("groq"), secret = true)
        heading("Groq model")
        val groqModel = field(store.model("groq"))

        heading("OpenRouter API key")
        val orKey = field(store.apiKey("openrouter"), secret = true)
        heading("OpenRouter model")
        val orModel = field(store.model("openrouter"))
        note("Keys are saved only on this phone.")

        heading("About you (used in replies)")
        val about = field(store.aboutMe, multiLine = true)

        heading("Replies per day (1 to ${Config.HARD_DAILY_CAP})")
        val cap = field(store.dailyCap.toString()).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        note("Only replies you actually send count. Skips don't.")

        heading("X searches (one per line)")
        val queries = field(store.queries.joinToString("\n"), multiLine = true).apply { textSize = 12f }

        val autoStart = CheckBox(this).apply {
            text = "Start by itself when I open the app"
            isChecked = store.autoStart
        }
        col.addView(autoStart)

        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = pad / 2 }
            col.addView(this)
        }

        button("Save") {
            store.provider = if (providers.checkedRadioButtonId == orRadio.id) "openrouter" else "groq"
            store.setApiKey("groq", groqKey.text.toString())
            store.setModel("groq", groqModel.text.toString())
            store.setApiKey("openrouter", orKey.text.toString())
            store.setModel("openrouter", orModel.text.toString())
            store.aboutMe = about.text.toString()
            store.dailyCap = cap.text.toString().toIntOrNull() ?: Config.HARD_DAILY_CAP
            store.queries = queries.text.toString().lines()
            store.autoStart = autoStart.isChecked
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            finish()
        }

        button("Reset searches to the defaults") {
            queries.setText(Config.DEFAULT_QUERIES.joinToString("\n"))
        }

        button("Search again today") {
            store.clearLeads()
            Toast.makeText(this, "Today's leads cleared. Tap Start for a new search.", Toast.LENGTH_LONG).show()
        }

        button("Sign out of X in this app") {
            AlertDialog.Builder(this)
                .setMessage("Sign out of X inside this app? You'll need to sign in again next time.")
                .setPositiveButton("Sign out") { _, _ ->
                    CookieManager.getInstance().removeAllCookies(null)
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
}
