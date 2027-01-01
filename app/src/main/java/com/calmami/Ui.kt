package com.calmami

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max

/** Stile dell'app in un solo posto: colori, forme e componenti. Le schermate sono costruite da codice con questi pezzi. */
object Ui {
    const val INK = 0xFF3A1F27.toInt()          // testo
    const val MUTED = 0xFF7A6068.toInt()        // testo secondario
    const val ROSE = 0xFFC92A5E.toInt()         // colore principale
    const val ROSE_SOFT = 0xFFFFE3EA.toInt()    // sfondi tenui
    const val LINE = 0xFFF5DCE3.toInt()         // bordi
    const val CARD = 0xFFFFFFFF.toInt()
    const val BLUE = 0xFF2F6FDB.toInt()         // ossigenazione
    const val GREEN = 0xFF1F8A5B.toInt()

    const val TAB_HOME = 0
    const val TAB_DATA = 1
    const val TAB_SETTINGS = 2

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun font(c: Context): Typeface? = try { ResourcesCompat.getFont(c, R.font.coiny_cyrillic) } catch (_: Exception) { null }
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    // ------------------------------------------------------------------ forme

    fun shape(c: Context, color: Int, radius: Int, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(c, radius).toFloat()
        if (stroke != null) setStroke(max(1, dp(c, 1)), stroke)
    }

    private fun ripple(c: Context, base: Drawable, radius: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x22C92A5E), base, shape(c, Color.WHITE, radius))

    // ------------------------------------------------------------------ schermata

    /**
     * Prepara una schermata: sfondo, contenuto che scorre e, se tab non e' null, la barra in basso.
     * Ritorna il contenitore in cui aggiungere le schede. Tiene conto di barra di stato, tacca, tastiera e gesti.
     */
    fun screen(a: Activity, tab: Int?): LinearLayout {
        val content = column(a)
        val scroll = ScrollView(a).apply {
            isFillViewport = true; clipToPadding = false; isVerticalScrollBarEnabled = false
            addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        }
        val root = FrameLayout(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFFFDCE5.toInt(), 0xFFFFF3F5.toInt(), 0xFFFFF9FA.toInt()))
            addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        val nav = tab?.let { navBar(a, it) }
        if (nav != null) root.addView(nav, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        a.setContentView(root)

        WindowCompat.setDecorFitsSystemWindows(a.window, false)
        WindowCompat.getInsetsController(a.window, root).apply { isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true }
        val side = dp(a, 20)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val keyboard = ime.bottom > bars.bottom
            nav?.visibility = if (keyboard) View.GONE else View.VISIBLE
            nav?.setPadding(0, 0, 0, bars.bottom)
            content.setPadding(side + bars.left, bars.top + dp(a, 20), side + bars.right, dp(a, 24))
            scroll.setPadding(0, 0, 0, if (keyboard) ime.bottom else bars.bottom + if (nav != null) dp(a, 72) else 0)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        return content
    }

    private fun navBar(a: Activity, current: Int): View {
        val bar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(CARD); val r = dp(a, 24).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            elevation = dp(a, 12).toFloat()
        }
        val items = listOf(Triple(TAB_HOME, "Home", R.drawable.ic_nav_home), Triple(TAB_DATA, "Dati", R.drawable.ic_nav_data), Triple(TAB_SETTINGS, "Impostazioni", R.drawable.ic_nav_settings))
        items.forEach { (tab, name, icon) ->
            val on = tab == current
            val item = column(a).apply {
                gravity = Gravity.CENTER; minimumHeight = dp(a, 72); isClickable = true; isFocusable = true; isSelected = on
                contentDescription = name
                addView(ImageView(a).apply {
                    setImageResource(icon); setColorFilter(if (on) ROSE else MUTED)
                    background = shape(a, if (on) ROSE_SOFT else Color.TRANSPARENT, 16)
                    setPadding(dp(a, 18), dp(a, 4), dp(a, 18), dp(a, 4))
                    layoutParams = LinearLayout.LayoutParams(dp(a, 60), dp(a, 32))
                })
                addView(label(a, name, 12f, if (on) ROSE else MUTED).apply { typeface = medium; gravity = Gravity.CENTER; setPadding(0, dp(a, 4), 0, 0) })
                setOnClickListener { if (!on) openTab(a, tab) }
            }
            bar.addView(item, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        return bar
    }

    /** Home resta sempre sotto; Dati e Impostazioni si sostituiscono a vicenda. */
    private fun openTab(a: Activity, tab: Int) {
        if (tab != TAB_HOME) a.startActivity(Intent(a, if (tab == TAB_DATA) DataActivity::class.java else SettingsActivity::class.java))
        if (a !is MainActivity) a.finish()
        @Suppress("DEPRECATION")
        a.overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
    }

    // ------------------------------------------------------------------ contenitori

    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    fun row(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun space(c: Context, h: Int) = View(c).apply { layoutParams = LinearLayout.LayoutParams(1, dp(c, h)) }

    fun card(c: Context, color: Int = CARD): LinearLayout = column(c).apply {
        background = shape(c, color, 24, if (color == CARD) LINE else null)
        val p = dp(c, 20); setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(c, 14) }
    }

    // ------------------------------------------------------------------ testi

    fun title(c: Context, text: String) = TextView(c).apply {
        this.text = text; textSize = 28f; setTextColor(INK); typeface = font(c); ViewCompat.setAccessibilityHeading(this, true)
    }
    fun sectionTitle(c: Context, text: String) = TextView(c).apply {
        this.text = text; textSize = 18f; setTextColor(INK); typeface = font(c); setPadding(0, 0, 0, dp(c, 8)); ViewCompat.setAccessibilityHeading(this, true)
    }
    fun label(c: Context, text: String, size: Float = 15f, color: Int = INK) = TextView(c).apply {
        this.text = text; textSize = size; setTextColor(color); setLineSpacing(0f, 1.15f)
    }
    fun strong(c: Context, text: String, size: Float = 15f, color: Int = INK) = label(c, text, size, color).apply { typeface = medium }

    // ------------------------------------------------------------------ comandi

    private fun baseButton(c: Context, text: String, fg: Int, bg: Drawable, onClick: () -> Unit) = Button(c).apply {
        this.text = text; isAllCaps = false; textSize = 16f; setTextColor(fg); typeface = medium
        stateListAnimator = null; minHeight = dp(c, 52); minimumHeight = dp(c, 52)
        background = ripple(c, bg, 18)
        setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 10) }
        setOnClickListener { onClick() }
    }
    /** Azione principale: una sola per scheda. */
    fun primary(c: Context, text: String, onClick: () -> Unit) = baseButton(c, text, Color.WHITE, shape(c, ROSE, 18), onClick)
    fun button(c: Context, text: String, onClick: () -> Unit) = baseButton(c, text, ROSE, shape(c, ROSE_SOFT, 18), onClick)
    fun textButton(c: Context, text: String, onClick: () -> Unit) = baseButton(c, text, ROSE, shape(c, Color.TRANSPARENT, 18), onClick)

    /** Scelta tra poche opzioni affiancate. */
    fun segmented(c: Context, names: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val box = row(c).apply { background = shape(c, CARD, 18, LINE); val p = dp(c, 4); setPadding(p, p, p, p) }
        names.forEachIndexed { i, n ->
            val on = i == selected
            box.addView(baseButton(c, n, if (on) Color.WHITE else MUTED, shape(c, if (on) ROSE else Color.TRANSPARENT, 14)) { if (!on) onPick(i) }.apply {
                textSize = 14f; isSelected = on; minHeight = dp(c, 48); minimumHeight = dp(c, 48); setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            })
        }
        return box
    }

    fun field(c: Context, name: String, value: String, type: Int, onChange: (String) -> Unit): LinearLayout = column(c).apply {
        addView(strong(c, name, 13f, MUTED).apply { setPadding(0, dp(c, 10), 0, dp(c, 4)) })
        addView(EditText(c).apply {
            setText(value); inputType = type; setSingleLine(); textSize = 16f; setTextColor(INK); hint = name; setHintTextColor(0xFFA58E95.toInt())
            background = shape(c, 0xFFFFF6F8.toInt(), 14, LINE)
            setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12)); minimumHeight = dp(c, 50)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { onChange(s?.toString()?.trim() ?: "") }
            })
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    fun switchRow(c: Context, text: String, checked: Boolean, onChange: (Boolean) -> Unit) = SwitchCompat(c).apply {
        this.text = text; isChecked = checked; textSize = 15f; setTextColor(INK); minimumHeight = dp(c, 52)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(ROSE, 0xFFFFFFFF.toInt()))
        trackTintList = ColorStateList(states, intArrayOf(0xFFF3A9BF.toInt(), 0xFFD9C6CC.toInt()))
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

    /** Numero grande con la sua etichetta. */
    fun tile(c: Context, value: String, name: String, color: Int = INK): LinearLayout = column(c).apply {
        background = shape(c, CARD, 20, LINE)
        setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
        addView(label(c, value, 26f, color).apply { typeface = font(c); setLineSpacing(0f, 1f) })
        addView(label(c, name, 13f, MUTED))
    }

    /** Dispone le viste su due colonne. */
    fun grid(c: Context, views: List<View>): LinearLayout = column(c).apply {
        views.chunked(2).forEach { pair ->
            addView(row(c).apply {
                gravity = Gravity.FILL_VERTICAL
                pair.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = dp(c, 12) }) }
                if (pair.size == 1) addView(View(c), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(c, 12) })
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(c, 12) })
        }
    }

    /** Mascotte con il suo fumetto. */
    fun mascotSays(c: Context, mascot: MascotView, bubble: TextView, size: Int = 96): LinearLayout = row(c).apply {
        addView(mascot, LinearLayout.LayoutParams(dp(c, size), dp(c, size)))
        bubble.background = shape(c, CARD, 20, LINE)
        bubble.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
        addView(bubble, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(c, 8) })
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(c, 14) }
    }
}
