package org.example.swipe

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView

internal enum class SwipeTone { NORMAL, QUIET, KEEP, QUEUE, PRIMARY, BARE, TAB, SELECTED_TAB }

internal class SwipeLook(private val c: Context) {
    val dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun token(day: String, night: String) = Color.parseColor(if (dark) night else day)
    val bg = token("#F8F4F7", "#18121C")
    val bgShade = bg
    val surface = token("#FFFBFE", "#231A27")
    val lifted = token("#EFE5EE", "#322638")
    val stroke = token("#DCCDDD", "#4C3B52")
    val ink = token("#281C2C", "#FEF5FD")
    val muted = token("#63536A", "#CBBCCD")
    val camera = token("#372841", "#282030")
    val cameraAlt = token("#211727", "#19131F")
    val cameraInk = Color.parseColor("#FFF4FF")
    val keep = token("#4E2667", "#F0D7FC")
    val keepPanel = token("#EADCF1", "#492E56")
    val queue = token("#7C3457", "#FACDE2")
    val queuePanel = token("#F4E5EC", "#3E2938")
    val primary = token("#4E2667", "#E5C8F2")
    val primaryInk = token("#FFFFFF", "#281335")
    val mutedTrack = token("#E8DCE9", "#3D2E44")
    val motion get() = ValueAnimator.areAnimatorsEnabled()
    val headline: Typeface by lazy {
        c.resources.getFont(R.font.montserrat_extra_bold)
    }
    fun dp(value: Int) = (c.resources.displayMetrics.density * value + 0.5f).toInt()
    fun solid(fill: Int, radius: Int = 10, line: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
        if (line != null) setStroke(dp(1), line)
    }

    fun shaded(vararg fills: Int, radius: Int = 0, line: Int? = null) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, fills).apply {
            cornerRadius = dp(radius).toFloat()
            if (line != null) setStroke(dp(1), line)
        }

    fun ripple(fill: Int, radius: Int = 10, border: Int? = null) = RippleDrawable(
        ColorStateList.valueOf(token("#293F204C", "#31FFFFFF")),
        solid(fill, radius, border),
        solid(Color.WHITE, radius),
    )

    fun text(s: String, size: Float = 16f, color: Int = ink, heading: Boolean = false) =
        TextView(c).apply {
            text = s; textSize = size; setTextColor(color)
            typeface = headline
            setAccessibilityHeading(heading)
            setLineSpacing(dp(2).toFloat(), 1f)
            includeFontPadding = false
        }

    fun tag(s: String) = text(s, 10f, muted).apply {
        letterSpacing = 0.09f
    }

    fun action(
        title: String, enabled: Boolean = true, tone: SwipeTone = SwipeTone.NORMAL,
        icon: String? = null, stackedIcon: Boolean = false, onClick: () -> Unit,
    ) = Button(c).apply {
        val (fill, fg) = when (tone) {
            SwipeTone.NORMAL -> surface to ink
            SwipeTone.QUIET -> lifted to ink
            SwipeTone.KEEP -> keepPanel to keep
            SwipeTone.QUEUE -> queuePanel to queue
            SwipeTone.PRIMARY -> primary to primaryInk
            SwipeTone.BARE -> Color.TRANSPARENT to muted
            SwipeTone.TAB -> Color.TRANSPARENT to muted
            SwipeTone.SELECTED_TAB -> keepPanel to keep
        }
        text = if (icon == null) title else icon + (if (stackedIcon) "\n" else "  ") + title
        contentDescription = title
        isAllCaps = false
        isEnabled = enabled
        textSize = 14f
        minHeight = dp(48); minimumHeight = dp(48); minWidth = 0; minimumWidth = 0
        setMinLines(1)
        setSingleLine(false)
        ellipsize = null
        gravity = Gravity.CENTER
        letterSpacing = 0f
        includeFontPadding = false
        typeface = headline
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(muted, fg),
        ))
        setPadding(dp(9), dp(7), dp(9), dp(7))
        stateListAnimator = null
        val border = stroke.takeIf { tone == SwipeTone.NORMAL }
        background = ripple(fill, 10, border)
        if (!enabled) alpha = .66f
        setOnClickListener { if (isEnabled) onClick() }
    }

    fun sortIcon(onClick: () -> Unit) = ImageButton(c).apply {
        setImageResource(R.drawable.swipe_sort)
        imageTintList = ColorStateList.valueOf(primaryInk)
        background = ripple(primary, 10)
        stateListAnimator = null
        minimumWidth = dp(48); minimumHeight = dp(48)
        scaleType = android.widget.ImageView.ScaleType.CENTER
        setPadding(0, 0, 0, 0)
        contentDescription = "Сортировка"
        tooltipText = "Сортировка"
        setOnClickListener { if (isEnabled) onClick() }
    }

    fun tabs(gallery: Button, queue: Button) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = solid(lifted, 12)
        inset(this, 3, 3)
        addView(gallery, LinearLayout.LayoutParams(0, -2, 1f))
        addView(queue, LinearLayout.LayoutParams(0, -2, 1f))
    }

    fun inset(view: View, horizontal: Int, vertical: Int) {
        view.setPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical))
    }
}
