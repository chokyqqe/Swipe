package org.example.swipe

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** Structural chrome stays mounted at the same viewport size; only the media and readouts change. */
internal class FixedGallery(
    c: Context, private val look: SwipeLook, val spec: FixedGallerySpec,
    onSort: () -> Unit, onGuide: () -> Unit, onQueue: () -> Unit,
    onUndo: () -> Unit, onDiscard: () -> Unit, onKeep: () -> Unit,
) {
    val root = LinearLayout(c)
    val media = FrameLayout(c)
    val image = ImageView(c)
    val placeholder = look.text("", 15f, look.cameraInk)
    val cue = look.text("", 14f)
    private val mediaBadge = look.text("", 11f, look.cameraInk)
    private val durationBadge = look.text("", 13f, look.cameraInk)
    private val progress = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal)
    private val counter = look.text("0 / 0", if (spec.compact) 12f else 14f, look.keep).apply {
        typeface = look.headline
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        maxLines = 1
    }
    private val date = look.text("—", if (spec.shortDock) 19f else if (spec.compact) 22f else 28f, heading = true)
    private val status = look.text("", 12f, look.muted)
    private val queue = control("Очередь · 0", SwipeTone.TAB, onQueue)
    private val undo = control("↶", SwipeTone.BARE, onUndo).apply { textSize = 23f }
    private val discard = control("На удаление", SwipeTone.QUEUE, onDiscard)
    private val keep = control("Оставить", SwipeTone.PRIMARY, onKeep)
    private val sort = look.sortIcon(onSort)
    private val guide = control("?", SwipeTone.BARE, onGuide)
    private val gallery = control("Галерея", SwipeTone.SELECTED_TAB) {}
    private val column = LinearLayout(c)
    private val rail = LinearLayout(c)

    init {
        root.orientation = if (spec.sideRail) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        column.orientation = LinearLayout.VERTICAL
        rail.orientation = LinearLayout.VERTICAL
        date.maxLines = 2
        date.minLines = if (spec.twoLineDate) 2 else 1
        date.breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
        date.ellipsize = TextUtils.TruncateAt.END
        date.letterSpacing = -.025f
        status.maxLines = 1
        status.ellipsize = TextUtils.TruncateAt.END
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        if (spec.compact && !spec.sideRail) status.visibility = View.GONE
        undo.contentDescription = "Отмена последнего решения"
        guide.contentDescription = "Как пользоваться"
        gallery.isSelected = true
        gallery.isClickable = false
        gallery.contentDescription = "Галерея: текущая вкладка"
        image.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO

        val track = look.solid(look.mutedTrack, 2)
        val level = ClipDrawable(look.solid(look.primary, 2), Gravity.LEFT, ClipDrawable.HORIZONTAL)
        progress.progressDrawable = LayerDrawable(arrayOf(track, level)).apply {
            setId(0, android.R.id.background); setId(1, android.R.id.progress)
        }
        progress.progressTintList = ColorStateList.valueOf(look.primary)
        progress.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        progress.max = 1

        media.background = look.shaded(look.camera, look.cameraAlt, radius = if (spec.compact) 21 else 29)
        media.clipToOutline = true
        media.isFocusable = true
        media.foreground = look.ripple(android.graphics.Color.TRANSPARENT, if (spec.compact) 21 else 29)
        media.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
        placeholder.gravity = Gravity.CENTER
        look.inset(placeholder, 18, 8)
        image.scaleType = ImageView.ScaleType.CENTER_INSIDE
        media.addView(image, FrameLayout.LayoutParams(-1, -1))
        cue.visibility = View.GONE
        cue.gravity = Gravity.CENTER
        cue.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        look.inset(cue, 12, 7)
        for ((badge, gravity) in listOf(mediaBadge to (Gravity.TOP or Gravity.LEFT),
            durationBadge to (Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))) {
            badge.gravity = Gravity.CENTER
            badge.background = look.solid(android.graphics.Color.parseColor("#EA261A2D"), 10)
            look.inset(badge, if (badge === durationBadge) 14 else 10, 7)
            badge.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            badge.visibility = View.GONE
            media.addView(badge, badgeParams(gravity))
        }
        media.addView(cue, badgeParams(Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        val progressLine = row().apply {
            addView(progress, LinearLayout.LayoutParams(0, dp(3), 1f))
            gap(10)
            addView(counter, LinearLayout.LayoutParams(-2, -2))
        }
        val useFullWidthDate = spec.twoLineDate && !spec.sideRail
        val chrome = row().apply {
            if (spec.sideRail) addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
            else addWeight(if (useFullWidthDate) progressLine else date)
            gap(6)
            addView(sort, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(guide, LinearLayout.LayoutParams(dp(48), -2))
        }
        val bottom = look.tabs(gallery, queue)
        val decisions = row().apply {
            addWeight(discard); gap(3)
            addView(undo, LinearLayout.LayoutParams(dp(48), -2))
            gap(3); addWeight(keep)
        }
        if (spec.sideRail) {
            root.addView(column, LinearLayout.LayoutParams(0, -1, 1.45f))
            root.gap(18)
            root.addView(rail, LinearLayout.LayoutParams(0, -1, 1f))
            column.addView(date)
            column.gap(5)
            column.addView(media, LinearLayout.LayoutParams(-1, 0, 1f))
            rail.addView(chrome)
            rail.gap(6)
            rail.addView(progressLine)
            if (!spec.shortDock) { rail.gap(6); rail.addView(status) }
            rail.addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
            rail.addView(decisions)
            rail.gap(6)
            rail.addView(bottom)
        } else {
            if (useFullWidthDate) {
                root.addView(date, LinearLayout.LayoutParams(-1, -2))
                root.gap(3)
                root.addView(chrome)
            } else {
                root.addView(chrome)
                root.gap(if (spec.compact) 4 else 7)
                root.addView(progressLine)
            }
            if (!spec.compact) { root.gap(4); root.addView(status) }
            root.gap(if (spec.compact) 7 else 11)
            root.addView(media, LinearLayout.LayoutParams(-1, 0, 1f))
            root.gap(if (spec.compact) 8 else 12)
            root.addView(decisions)
            root.gap(if (spec.compact) 7 else 12)
            root.addView(bottom)
        }
    }

    fun bind(text: String, message: String, total: Int, reviewed: Int, queued: Int, canAct: Boolean, canUndo: Boolean, working: Boolean) {
        if (date.text.toString() != text) date.text = text
        val counterText = "$reviewed / $total"
        if (counter.text.toString() != counterText) {
            counter.text = counterText
            counter.contentDescription = "Просмотрено $reviewed из $total"
        }
        if (status.text.toString() != message) status.text = message
        if (status.parent == null) date.contentDescription = if (message.isBlank()) text else "$text. $message"
        else date.contentDescription = null
        if (progress.max != total.coerceAtLeast(1)) progress.max = total.coerceAtLeast(1)
        if (progress.progress != reviewed) progress.progress = reviewed
        val queueText = "Очередь · $queued"
        if (queue.text.toString() != queueText) { queue.text = queueText; queue.contentDescription = "Очередь, файлов: $queued" }
        for ((button, enabled) in listOf(discard to canAct, keep to canAct, undo to canUndo, queue to !working,
            sort to !working, guide to !working)) {
            if (button.isEnabled != enabled) {
                button.isEnabled = enabled
                button.alpha = if (enabled) 1f else .58f
            }
        }
    }

    fun showMedia(isVideo: Boolean, duration: String?) {
        mediaBadge.text = "Видео"
        mediaBadge.visibility = if (isVideo) View.VISIBLE else View.GONE
        durationBadge.text = duration.orEmpty()
        durationBadge.visibility = if (isVideo && duration != null) View.VISIBLE else View.GONE
        media.contentDescription = if (isVideo) {
            if (duration == null) "Открыть видео" else "Открыть видео, длительность $duration"
        } else "Открыть фотографию"
        media.isClickable = true
        media.isFocusable = true
        media.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun resetCard() {
        media.animate().cancel(); media.alpha = 1f; media.translationX = 0f; media.rotation = 0f
        image.animate().cancel(); image.alpha = 1f; image.translationX = 0f; image.rotation = 0f
        image.setImageDrawable(null)
        cue.visibility = View.GONE
        mediaBadge.visibility = View.GONE
        durationBadge.visibility = View.GONE
        media.contentDescription = null
        media.isClickable = false
        media.isFocusable = false
        media.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        placeholder.visibility = View.VISIBLE
    }

    private fun control(s: String, tone: SwipeTone, click: () -> Unit): Button =
        look.action(s, tone = tone, onClick = click).apply {
            if (spec.compact) {
                textSize = 12f
                setPadding(dp(4), dp(5), dp(4), dp(5))
            }
        }
    private fun badgeParams(gravity: Int) = FrameLayout.LayoutParams(-2, -2, gravity).apply {
        setMargins(dp(10), dp(10), dp(10), dp(10))
    }
    private fun dp(v: Int) = look.dp(v)
    private fun row() = LinearLayout(root.context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.addWeight(v: View, weight: Float = 1f) = addView(v, LinearLayout.LayoutParams(0, -2, weight))
    private fun LinearLayout.gap(v: Int) = addView(View(context),
        if (orientation == LinearLayout.VERTICAL) LinearLayout.LayoutParams(1, dp(v))
        else LinearLayout.LayoutParams(dp(v), 1))
}
