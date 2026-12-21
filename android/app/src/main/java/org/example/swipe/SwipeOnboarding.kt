package org.example.swipe

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min

/** A self-contained demonstration. It never opens media or makes a real review decision. */
object SwipeOnboarding {
    fun show(activity: Activity, onFinished: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        val p = Palette.forContext(activity)
        val reduceMotion = {
            !ValueAnimator.areAnimatorsEnabled() ||
                (activity.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true)
        }
        val titleFont = activity.resources.getFont(R.font.montserrat_extra_bold)
        val bodyFont = titleFont
        fun dp(value: Int) = activity.dp(value)
        fun label(value: String, size: Float, tint: Int, face: Typeface = bodyFont) = TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(tint)
            typeface = face
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        fun button(title: String, description: String, fill: Int, ink: Int, action: () -> Unit) =
            Button(activity).apply {
                text = title
                contentDescription = description
                isAllCaps = false
                textSize = 16f
                typeface = bodyFont
                setTextColor(ink)
                minHeight = dp(52)
                minimumHeight = dp(52)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                gravity = Gravity.CENTER
                stateListAnimator = null
                background = RippleDrawable(
                    ColorStateList.valueOf(p.ripple),
                    rounded(activity, fill, 10),
                    null,
                )
                setOnClickListener { action() }
            }

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(false)
        var completedByUser = false
        fun finish() {
            completedByUser = true
            dialog.dismiss()
        }

        val column = NarrowColumn(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(10), dp(22), dp(16))
        }
        fun add(view: View, top: Int = 0, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) {
            column.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height).apply {
                topMargin = dp(top)
            })
        }
        val demo = DemoStage(activity, p, reduceMotion)
        add(label("ПОДСКАЗКА", 12f, p.accentText).apply { letterSpacing = 0.14f }, 8)
        add(label("Два свайпа. Вот и всё.", 31f, p.ink, titleFont).apply {
            isAccessibilityHeading = true
        }, 10)
        add(label("Попробуйте кнопки на учебной карточке. Галерея не изменится.", 16f, p.secondary), 4)
        add(demo, 15)
        val left = button("← На удаление", "Показать свайп влево: в очередь на удаление", p.leftBg, p.leftInk) { demo.preview(-1) }
        val right = button("Оставить →", "Показать свайп вправо: оставить", p.rightBg, p.rightInk) { demo.preview(1) }
        val cfg = activity.resources.configuration
        if (cfg.screenWidthDp >= 360 && cfg.fontScale <= 1.30f) {
            add(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                })
                addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }, 10)
        } else {
            add(left, 10)
            add(right, 8)
        }
        add(label("Влево — в очередь, не удаляет фото. Вправо — оставить и перейти дальше.", 14f, p.secondary), 7)
        add(button("Понятно", "Закончить подсказку", p.action, p.onAction, ::finish), 16)
        add(button("Пропустить", "Пропустить подсказку", p.fill, p.ink, ::finish), 8)

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            setBackgroundColor(p.fill)
            clipToPadding = true
            isVerticalScrollBarEnabled = false
            addView(column, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ))
            setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        }
        dialog.setContentView(scroll)
        dialog.setOnCancelListener { completedByUser = true }
        dialog.setOnDismissListener {
            demo.stop()
            if (completedByUser && !activity.isDestroyed && !activity.isFinishing) onFinished()
        }
        dialog.show()
        // Access the window only after content and decor exist. In particular, do not request
        // a WindowInsetsController during Activity startup (the system window may not be ready yet).
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(p.fill))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        scroll.requestApplyInsets()
        demo.post { demo.introduce() }
    }

    private class NarrowColumn(context: Context) : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = min(MeasureSpec.getSize(widthMeasureSpec), context.dp(480))
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
        }
    }

    private class DemoStage(
        context: Context,
        private val p: Palette,
        private val reduceMotion: () -> Boolean,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shape = Path()
        private val clip = Path()
        private val box = RectF()
        private var position = 0f
        private var animator: ValueAnimator? = null
        private var interacted = false

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            minimumHeight = context.dp(150)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val preferred = (width * .61f).toInt().coerceIn(context.dp(175), context.dp(228))
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(preferred, heightMeasureSpec))
        }

        fun introduce() {
            if (interacted || reduceMotion() || !isAttachedToWindow) return
            animateCard(floatArrayOf(0f, 0f, -.95f, -.95f, 0f, 0f, .95f, .95f, 0f), 4850)
        }

        fun preview(direction: Int) {
            interacted = true
            stop()
            if (reduceMotion()) {
                // Equivalent visual indication, with no movement or delayed flashing.
                position = direction * .62f
                invalidate()
            } else {
                animateCard(floatArrayOf(0f, direction * .98f, direction * .98f, 0f), 1350)
            }
        }

        private fun animateCard(stops: FloatArray, millis: Long) {
            stop()
            animator = ValueAnimator.ofFloat(*stops).apply {
                duration = millis
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    position = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stop() {
            animator?.removeAllUpdateListeners()
            animator?.cancel()
            animator = null
            position = 0f
            invalidate()
        }

        override fun onDetachedFromWindow() {
            stop()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val dp = resources.displayMetrics.density
            val cx = w / 2
            val cy = h / 2
            roundedRect(canvas, 0f, 0f, w, h, 23 * dp, p.stage)
            val stageClip = canvas.save()
            clip.reset()
            box.set(0f, 0f, w, h)
            clip.addRoundRect(box, 23 * dp, 23 * dp, Path.Direction.CW)
            canvas.clipPath(clip)

            paint.color = p.stageDots
            var dx = 11 * dp
            while (dx < w) {
                var dy = 11 * dp
                while (dy < h) {
                    canvas.drawCircle(dx, dy, dp, paint)
                    dy += 15 * dp
                }
                dx += 15 * dp
            }
            val cw = min(w * .55f, h * .94f)
            val ch = min(h * .76f, cw * 1.10f)
            val arrowOffset = w * .38f
            drawArrow(canvas, cx - arrowOffset, cy, -1, position < -.22f)
            drawArrow(canvas, cx + arrowOffset, cy, 1, position > .22f)

            val underlay = canvas.save()
            canvas.translate(cx + 7 * dp, cy + 4 * dp)
            canvas.rotate(9f)
            roundedRect(canvas, -cw / 2, -ch / 2, cw / 2, ch / 2, 17 * dp, p.backCard)
            canvas.restoreToCount(underlay)

            val card = canvas.save()
            canvas.translate(cx + position * w * .28f, cy)
            canvas.rotate(11f * position)
            roundedRect(canvas, -cw / 2, -ch / 2 + 5 * dp, cw / 2, ch / 2 + 5 * dp, 16 * dp, p.stageDots)
            roundedRect(canvas, -cw / 2, -ch / 2, cw / 2, ch / 2, 16 * dp, p.card)
            val inset = 8 * dp
            val imageHeight = ch - 30 * dp
            val imageLeft = -cw / 2 + inset
            val imageTop = -ch / 2 + inset
            val imageWidth = cw - 2 * inset
            drawSyntheticImage(canvas, imageLeft, imageTop, imageWidth, imageHeight, 10 * dp)
            val markerTint = when {
                position < -.22f -> p.leftInk
                position > .22f -> p.rightInk
                else -> p.accentText
            }
            val lineY = imageTop + imageHeight + 9 * dp
            roundedRect(canvas, imageLeft, lineY, imageLeft + imageWidth * .43f, lineY + 3 * dp, 2 * dp, markerTint)
            roundedRect(canvas, imageLeft + imageWidth * .49f, lineY, imageLeft + imageWidth * .66f,
                lineY + 3 * dp, 2 * dp, p.stageDots)
            canvas.restoreToCount(card)
            canvas.restoreToCount(stageClip)
        }

        private fun drawSyntheticImage(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float) {
            if (w <= 0f || h <= 0f) return
            val saved = canvas.save()
            box.set(x, y, x + w, y + h)
            clip.reset()
            clip.addRoundRect(box, r, r, Path.Direction.CW)
            canvas.clipPath(clip)
            canvas.translate(x, y)
            canvas.scale(w / 100f, h / 100f)
            paint.color = p.sky
            canvas.drawRect(0f, 0f, 100f, 100f, paint)
            paint.color = p.sun
            canvas.drawCircle(74f, 27f, 12f, paint)
            hill(canvas, p.midHill, 0f, 69f, 31f, 38f, 56f, 65f, 79f, 45f, 100f, 68f)
            hill(canvas, p.frontHill, 0f, 84f, 25f, 61f, 50f, 81f, 77f, 64f, 100f, 80f)
            canvas.restoreToCount(saved)
        }

        private fun hill(canvas: Canvas, tint: Int, vararg xy: Float) {
            shape.reset()
            shape.moveTo(xy[0], xy[1])
            for (i in 2 until xy.size step 2) shape.lineTo(xy[i], xy[i + 1])
            shape.lineTo(100f, 100f)
            shape.lineTo(0f, 100f)
            shape.close()
            paint.color = tint
            canvas.drawPath(shape, paint)
        }

        private fun drawArrow(canvas: Canvas, x: Float, y: Float, direction: Int, active: Boolean) {
            val dp = resources.displayMetrics.density
            val tint = if (direction < 0) p.leftInk else p.rightInk
            paint.color = if (direction < 0) p.leftBg else p.rightBg
            canvas.drawCircle(x, y, (if (active) 20 else 17) * dp, paint)
            paint.color = tint
            paint.strokeWidth = (if (active) 2.6f else 2.1f) * dp
            paint.strokeCap = Paint.Cap.ROUND
            val tip = x + direction * 6 * dp
            val bend = x + direction * dp
            canvas.drawLine(x - direction * 6 * dp, y, tip, y, paint)
            canvas.drawLine(tip, y, bend, y - 5 * dp, paint)
            canvas.drawLine(tip, y, bend, y + 5 * dp, paint)
        }

        private fun roundedRect(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, radius: Float, tint: Int) {
            box.set(left, top, right, bottom)
            paint.color = tint
            canvas.drawRoundRect(box, radius, radius, paint)
        }
    }

    private data class Palette(
        val fill: Int, val ink: Int, val secondary: Int, val accentText: Int,
        val stage: Int, val stageDots: Int, val leftBg: Int, val leftInk: Int,
        val rightBg: Int, val rightInk: Int, val action: Int, val onAction: Int,
        val card: Int, val backCard: Int, val sky: Int, val sun: Int,
        val midHill: Int, val frontHill: Int, val ripple: Int,
    ) {
        companion object {
            fun forContext(context: Context): Palette {
                val isDark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
                fun c(hex: String) = Color.parseColor(hex)
                return if (isDark) Palette(
                    c("#18121C"), c("#FEF5FD"), c("#CBBCCD"), c("#E5C8F2"),
                    c("#231A27"), c("#4C3B52"), c("#3E2938"), c("#FACDE2"),
                    c("#492E56"), c("#F0D7FC"), c("#E5C8F2"), c("#281335"),
                    c("#F1E6FF"), c("#8E76AD"), c("#AD91D0"), c("#FFE2AC"),
                    c("#725891"), c("#403158"), c("#33E5C8F2"),
                ) else Palette(
                    c("#F8F4F7"), c("#281C2C"), c("#63536A"), c("#4E2667"),
                    c("#EFE5EE"), c("#DCCDDD"), c("#F4E5EC"), c("#7C3457"),
                    c("#EADCF1"), c("#4E2667"), c("#4E2667"), Color.WHITE,
                    Color.WHITE, c("#BA9CDC"), c("#D6C3F0"), c("#FFF0BC"),
                    c("#9B83C0"), c("#604584"), c("#334E2667"),
                )
            }
        }
    }

    private fun rounded(context: Context, fill: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = context.dp(radiusDp).toFloat()
    }

    private fun Context.dp(value: Int): Int = (resources.displayMetrics.density * value + .5f).toInt()
}
