package id.obscura.plugin.uikit

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Ultra-lightweight native Android View builders matching Obscura's Darkroom
 * aesthetic (#0D0E10 canvas, #17191D surface, #E6A853 amber pinhole accent)
 * with zero Compose/Material3 overhead so dynamic plugins stay tiny.
 */
object DarkroomUi {
    const val BG = 0xFF0D0E10.toInt()
    const val SURFACE = 0xFF17191D.toInt()
    const val WELL = 0xFF121418.toInt()
    const val OUTLINE = 0xFF282C33.toInt()
    const val ACCENT = 0xFFE6A853.toInt()
    const val PAPER = 0xFFF2EFE9.toInt()
    const val MUTED = 0xFF9BA1AD.toInt()
    const val DIM = 0xFF6B7280.toInt()
    const val SUCCESS = 0xFF5FB884.toInt()
    const val DANGER = 0xFFE56B6F.toInt()

    fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun roundedBg(fill: Int, stroke: Int = OUTLINE, radiusDp: Int = 14, ctx: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) {
                setStroke(dp(ctx, 1), stroke)
            }
        }

    fun screen(
        ctx: Context,
        title: String,
        subtitle: String,
        onBack: () -> Unit,
        content: LinearLayout.() -> Unit,
    ): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Top bar
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 10))
        }
        val backBtn = TextView(ctx).apply {
            text = "←"
            setTextColor(PAPER)
            textSize = 20f
            setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 14), dp(ctx, 4))
            setOnClickListener { onBack() }
        }
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(ctx).apply {
            text = title
            setTextColor(PAPER)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(ctx).apply {
            text = subtitle
            setTextColor(MUTED)
            textSize = 12f
        })
        header.addView(backBtn)
        header.addView(titleCol)
        root.addView(header)

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 18), dp(ctx, 6), dp(ctx, 18), dp(ctx, 32))
        }
        body.content()
        scroll.addView(body)
        root.addView(scroll)
        return root
    }

    fun LinearLayout.card(block: LinearLayout.() -> Unit): LinearLayout {
        val c = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(SURFACE, OUTLINE, 14, context)
            setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = dp(context, 12)
            layoutParams = lp
        }
        c.block()
        addView(c)
        return c
    }

    fun LinearLayout.label(text: String, color: Int = MUTED, sizeSp: Float = 12f, bold: Boolean = false): TextView {
        val tv = TextView(context).apply {
            this.text = text
            setTextColor(color)
            textSize = sizeSp
            if (bold) typeface = Typeface.DEFAULT_BOLD
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = dp(context, 6)
            layoutParams = lp
        }
        addView(tv)
        return tv
    }

    fun LinearLayout.inputField(
        hint: String,
        initial: String = "",
        password: Boolean = false,
        multiline: Boolean = false,
    ): EditText {
        val et = EditText(context).apply {
            this.hint = hint
            setText(initial)
            setTextColor(PAPER)
            setHintTextColor(DIM)
            textSize = 14f
            background = roundedBg(WELL, OUTLINE, 10, context)
            setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (multiline) minLines = 3
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = dp(context, 10)
            layoutParams = lp
        }
        addView(et)
        return et
    }

    fun LinearLayout.primaryButton(text: String, onClick: () -> Unit): Button {
        val btn = Button(context).apply {
            this.text = text
            isAllCaps = false
            setTextColor(BG)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(ACCENT, Color.TRANSPARENT, 12, context)
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = dp(context, 8)
            layoutParams = lp
            setOnClickListener { onClick() }
        }
        addView(btn)
        return btn
    }

    fun LinearLayout.secondaryButton(text: String, onClick: () -> Unit): Button {
        val btn = Button(context).apply {
            this.text = text
            isAllCaps = false
            setTextColor(PAPER)
            textSize = 14f
            background = roundedBg(WELL, OUTLINE, 12, context)
            setPadding(dp(context, 16), dp(context, 11), dp(context, 16), dp(context, 11))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = dp(context, 8)
            layoutParams = lp
            setOnClickListener { onClick() }
        }
        addView(btn)
        return btn
    }

    fun LinearLayout.chipRow(
        options: List<String>,
        initialIndex: Int = 0,
        onSelected: (Int) -> Unit,
    ): LinearLayout {
        var selected = initialIndex
        val buttons = mutableListOf<TextView>()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = dp(context, 10)
            layoutParams = lp
        }
        fun refresh() {
            buttons.forEachIndexed { idx, tv ->
                val active = idx == selected
                tv.background = roundedBg(
                    fill = if (active) ACCENT else WELL,
                    stroke = if (active) ACCENT else OUTLINE,
                    radiusDp = 10,
                    ctx = context,
                )
                tv.setTextColor(if (active) BG else PAPER)
            }
        }
        options.forEachIndexed { idx, label ->
            val tv = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(context, 8), dp(context, 9), dp(context, 8), dp(context, 9))
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (idx > 0) lp.leftMargin = dp(context, 6)
                layoutParams = lp
                setOnClickListener {
                    selected = idx
                    refresh()
                    onSelected(idx)
                }
            }
            buttons.add(tv)
            row.addView(tv)
        }
        refresh()
        addView(row)
        return row
    }
}
