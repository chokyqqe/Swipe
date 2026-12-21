package org.example.swipe

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.TargetApi
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.ContentResolver
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Insets
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.WeakHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Fullscreen modal with an inset, aspect-fit content card. Read-only and window-local. */
object QueueMediaPreview {
    // UI-thread confined. Fast repeat taps should never start another decoder/player.
    private val open = WeakHashMap<Activity, Preview>()

    fun show(activity: Activity, thumbnail: View, uri: Uri, isVideo: Boolean) {
        if (activity.isFinishing || activity.isDestroyed || uri.scheme != ContentResolver.SCHEME_CONTENT) return
        if (open.containsKey(activity)) return
        val session = Preview(activity, thumbnail, uri, isVideo)
        open[activity] = session
        session.show()
    }

    private class Preview(
        private val activity: Activity,
        private val thumbnail: View,
        private val uri: Uri,
        private val isVideo: Boolean,
    ) : Application.ActivityLifecycleCallbacks {
        private val dark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        private val violet = Color.parseColor(if (dark) "#DCCBFF" else "#4E2D87")
        private val chip = Color.parseColor(if (dark) "#241D36" else "#FFF9FF")
        private val mediaBackground = Color.parseColor("#100E17")
        private val extraBold = runCatching { activity.resources.getFont(R.font.montserrat_extra_bold) }
            .getOrElse { Typeface.DEFAULT }
        private val dialog = object : Dialog(activity) {
            @Deprecated("Predictive Back is registered on API 33+; older Android calls this.")
            override fun onBackPressed() = close()
        }
        private val root = FrameLayout(activity)
        private val dim = View(activity)
        private val card = FrameLayout(activity)
        private val poster = ImageView(activity)
        private val status = TextView(activity)
        private val exit = Button(activity)
        private val resetZoom = Button(activity)
        private val rotate = Button(activity)
        private val toggle = View(activity)
        private val elapsed = if (isVideo) TextView(activity) else null
        private val remaining = if (isVideo) TextView(activity) else null
        private val scrub = if (isVideo) SeekBar(activity) else null
        private val timeline = if (isVideo) LinearLayout(activity) else null
        private val ui = Handler(Looper.getMainLooper())
        private var scrubbing = false
        private var seekPendingUntil = 0L
        private var dragged = false
        private val tick = object : Runnable {
            override fun run() {
                if (refreshTimeline()) ui.postDelayed(this, 250)
            }
        }
        private val texture = if (isVideo) TextureView(activity) else null
        private val matrix = Matrix()
        private val viewport = PreviewViewport()
        private val tapGate = PreviewTapGate(ViewConfiguration.get(activity).scaledTouchSlop.toFloat())
        private var touchPointer = MotionEvent.INVALID_POINTER_ID
        private var touchX = 0f
        private var touchY = 0f
        private var pinchX = 0f
        private var pinchY = 0f
        private val scaler = ScaleGestureDetector(activity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                tapGate.multitouch()
                pinchX = detector.focusX
                pinchY = detector.focusY
                return true
            }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                viewport.pan(detector.focusX - pinchX, detector.focusY - pinchY)
                viewport.pinch(detector.scaleFactor, detector.focusX, detector.focusY)
                pinchX = detector.focusX
                pinchY = detector.focusY
                applyMediaTransform()
                return true
            }
        }).apply {
            // A single-finger double tap must never turn into quick-scale.
            isQuickScaleEnabled = false
            isStylusScaleEnabled = false
        }
        private val relativeStart = RectF()
        private val target = RectF()
        private var sourceOnScreen = thumbBounds()
        private var insets = Insets.NONE
        private var animator: ValueAnimator? = null
        private var layoutWatcher: ViewTreeObserver.OnPreDrawListener? = null
        private var unregisterBack: (() -> Unit)? = null
        private var decoder: ExecutorService? = null
        private var closeStarted = false
        private var released = false
        private var initialLayout = true
        private var mediaStarted = false
        private var wantedPlay = true
        private var playerReady = false
        private var player: MediaPlayer? = null
        private var videoSurface: Surface? = null
        private var videoW = 0
        private var videoH = 0
        private var metadataW = 0
        private var metadataH = 0
        private var metadataRotation = 0
        private var resumePosition = 0
        private var videoFailed = false
        private var restoreOrientation: Int? = null
        private val sourceOrientation = activity.resources.configuration.orientation
        private val audio = activity.getSystemService(AudioManager::class.java)
        private val playbackAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
        private var audioRequest: AudioFocusRequest? = null
        private var audioGranted = false
        private var awaitingFocusGain = false
        private val audioListener = AudioManager.OnAudioFocusChangeListener { change ->
            if (!released && !closeStarted && audioRequest != null) when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    audioGranted = true
                    awaitingFocusGain = false
                    updatePlayback()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    audioGranted = false
                    awaitingFocusGain = true
                    updatePlayback()
                }
                AudioManager.AUDIOFOCUS_LOSS -> {
                    wantedPlay = false
                    releaseAudioFocus()
                    updatePlayback()
                }
            }
        }

        fun show() {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setCanceledOnTouchOutside(false)
            dim.setBackgroundColor(Color.parseColor("#180F2B"))
            dim.alpha = 0f
            dim.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            dim.setOnClickListener { close() }
            root.addView(dim, fill())
            card.visibility = View.INVISIBLE
            card.pivotX = 0f
            card.pivotY = 0f
            card.isClickable = true // A tap on a photo stays inside the modal.
            card.background = shape(mediaBackground, 13)
            card.clipToOutline = true
            card.elevation = dp(11f)
            root.addView(card, FrameLayout.LayoutParams(1, 1))
            texture?.let { video ->
                video.isOpaque = true
                video.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                card.addView(video, fill())
                video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncMediaBounds() }
            }
            poster.scaleType = ImageView.ScaleType.MATRIX
            poster.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncMediaBounds() }
            poster.contentDescription = if (isVideo) null else "Предпросмотр фотографии"
            if (isVideo) poster.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            (thumbnail as? ImageView)?.drawable?.constantState?.newDrawable(activity.resources)?.let(poster::setImageDrawable)
            card.addView(poster, fill())
            toggle.setOnTouchListener { _, event -> touchMedia(event) }
            if (isVideo) {
                toggle.contentDescription = "Видео. Воспроизвести или поставить на паузу."
                toggle.isFocusable = true
                toggle.setOnClickListener {
                    if (!closeStarted && !videoFailed) {
                        wantedPlay = !wantedPlay
                        if (!wantedPlay) releaseAudioFocus()
                        updatePlayback()
                    }
                }
            } else {
                toggle.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            card.addView(toggle, fill())
            status.text = if (isVideo) "Открываем видео…" else "Открываем фотографию…"
            status.setTextColor(Color.WHITE)
            status.textSize = 15f
            status.typeface = extraBold
            status.gravity = Gravity.CENTER
            status.setPadding(dp(12f).toInt(), dp(7f).toInt(), dp(12f).toInt(), dp(7f).toInt())
            status.background = shape(Color.parseColor("#DE241D36"), 12)
            status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            card.addView(status, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
            ).apply { marginStart = dp(14f).toInt(); marginEnd = marginStart })
            exit.text = "×"
            exit.contentDescription = "Закрыть предпросмотр"
            exit.textSize = 24f
            exit.typeface = extraBold
            exit.setTextColor(violet)
            exit.setAllCaps(false)
            exit.gravity = Gravity.CENTER
            exit.setPadding(0, 0, 0, 0)
            exit.stateListAnimator = null
            exit.background = RippleDrawable(ColorStateList.valueOf(0x334E2D87), shape(chip, 12), null)
            exit.setOnClickListener { close() }
            exit.alpha = 0f
            val hit = dp(48f).toInt()
            card.addView(exit, FrameLayout.LayoutParams(hit, hit, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(10f).toInt()
                marginEnd = dp(10f).toInt()
            })
            configureControl(resetZoom, "1×", "Сбросить масштаб", 16f) {
                viewport.reset()
                applyMediaTransform()
            }
            resetZoom.visibility = View.GONE
            card.addView(resetZoom, FrameLayout.LayoutParams(hit, hit, Gravity.TOP or Gravity.START).apply {
                topMargin = dp(10f).toInt()
                marginStart = dp(10f).toInt()
            })
            configureControl(rotate, "↻", "Альбомный режим", 23f, ::toggleLandscape)
            rotate.visibility = View.GONE
            card.addView(rotate, FrameLayout.LayoutParams(hit, hit, Gravity.TOP or Gravity.START).apply {
                topMargin = dp(10f).toInt()
                marginStart = dp(10f).toInt()
            })
            addTimeline()
            root.setOnApplyWindowInsetsListener { _, current ->
                val next = current.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                if (insets != next) {
                    insets = next
                    if (!initialLayout && !closeStarted) retarget()
                }
                current
            }
            root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                if (!initialLayout && !closeStarted && (r - l != oldR - oldL || b - t != oldB - oldT)) retarget()
            }
            dialog.setContentView(root)
            if (isVideo) dialog.volumeControlStream = AudioManager.STREAM_MUSIC
            // Decor already exists once content is set: disable the system enter effect
            // before showing so only our shared-bounds animation is visible.
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setWindowAnimations(0)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
            dialog.setOnDismissListener { clear() }
            try {
                dialog.show()
            } catch (_: WindowManager.BadTokenException) {
                clear()
                return
            }
            // Native decor now exists. Do not call Window.getInsetsController.
            dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            if (Build.VERSION.SDK_INT >= 33) unregisterBack = Back33.register(dialog, ::close)
            activity.application.registerActivityLifecycleCallbacks(this)
            root.requestApplyInsets()
            layoutWatcher = ViewTreeObserver.OnPreDrawListener {
                if (root.width <= 0 || root.height <= 0 || released) return@OnPreDrawListener true
                val windowInsets = root.rootWindowInsets
                if (windowInsets != null) {
                    insets = windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                }
                computeTarget()
                val start = inRoot(sourceOnScreen) ?: RectF(target)
                card.visibility = View.VISIBLE
                applyVisual(start, 0f)
                if (card.width != card.layoutParams.width || card.height != card.layoutParams.height) {
                    // Wait for the target-size layout before painting the first transformed
                    // frame. Otherwise the 1x1 placeholder could flash at the starting corner.
                    return@OnPreDrawListener false
                }
                removeWatcher()
                initialLayout = false
                if (!closeStarted) {
                    morph(start, RectF(target), 0f, .80f, 275) {
                        exit.alpha = 1f
                        timeline?.alpha = 1f
                    }
                    startMedia()
                }
                true
            }.also { root.viewTreeObserver.addOnPreDrawListener(it) }
        }

        private fun computeTarget() {
            val x = insets.left.toFloat()
            val y = insets.top.toFloat()
            val w = (root.width - insets.left - insets.right).coerceAtLeast(1).toFloat()
            val h = (root.height - insets.top - insets.bottom).coerceAtLeast(1).toFloat()
            val tw = min(dp(730f), w - min(dp(34f), w * .13f)).coerceAtLeast(1f)
            val th = min(dp(820f), h - min(dp(58f), h * .17f)).coerceAtLeast(1f)
            target.set(x + (w - tw) / 2, y + (h - th) / 2, x + (w + tw) / 2, y + (h + th) / 2)
            val params = card.layoutParams
            val width = target.width().roundToInt().coerceAtLeast(1)
            val height = target.height().roundToInt().coerceAtLeast(1)
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
                card.layoutParams = params
            }
        }

        private fun retarget() {
            if (released) return
            cancelAnimation()
            computeTarget()
            applyVisual(target, .80f)
            exit.alpha = 1f
            timeline?.alpha = 1f
            dragged = false
            tapGate.cancel()
            syncMediaBounds()
            syncRotateControl()
        }

        private fun thumbBounds(): RectF? {
            if (!thumbnail.isAttachedToWindow || !thumbnail.isShown) return null
            val clipped = Rect()
            if (!thumbnail.getLocalVisibleRect(clipped) || clipped.width() <= 0 || clipped.height() <= 0) return null
            val origin = IntArray(2)
            thumbnail.getLocationOnScreen(origin)
            return RectF(
                origin[0] + clipped.left.toFloat(), origin[1] + clipped.top.toFloat(),
                origin[0] + clipped.right.toFloat(), origin[1] + clipped.bottom.toFloat(),
            )
        }

        private fun inRoot(onScreen: RectF?): RectF? {
            if (onScreen == null) return null
            val origin = IntArray(2)
            root.getLocationOnScreen(origin)
            relativeStart.set(onScreen)
            relativeStart.offset(-origin[0].toFloat(), -origin[1].toFloat())
            if (!RectF.intersects(relativeStart, RectF(0f, 0f, root.width.toFloat(), root.height.toFloat()))) return null
            return RectF(relativeStart)
        }

        private fun applyVisual(rect: RectF, opacity: Float) {
            val w = card.layoutParams.width.coerceAtLeast(1)
            val h = card.layoutParams.height.coerceAtLeast(1)
            card.translationX = rect.left
            card.translationY = rect.top
            card.scaleX = rect.width() / w
            card.scaleY = rect.height() / h
            dim.alpha = opacity
        }

        private fun currentRect(): RectF {
            val l = card.translationX
            val t = card.translationY
            return RectF(l, t, l + card.layoutParams.width * card.scaleX, t + card.layoutParams.height * card.scaleY)
        }

        private fun morph(from: RectF, to: RectF, a: Float, b: Float, millis: Long, done: () -> Unit) {
            cancelAnimation()
            if (!shouldAnimate()) {
                applyVisual(to, b)
                done()
                return
            }
            val r = RectF()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = millis
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener {
                    val f = it.animatedValue as Float
                    fun lerp(x: Float, y: Float) = x + (y - x) * f
                    r.set(lerp(from.left, to.left), lerp(from.top, to.top),
                        lerp(from.right, to.right), lerp(from.bottom, to.bottom))
                    applyVisual(r, lerp(a, b))
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        animator = null
                        done()
                    }
                })
                start()
            }
        }

        private fun shouldAnimate(): Boolean = ValueAnimator.areAnimatorsEnabled() &&
            activity.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true

        private fun startMedia() {
            if (mediaStarted || closeStarted || released) return
            mediaStarted = true
            if (isVideo) {
                val video = texture ?: return
                readVideoDescription()
                video.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        if (!closeStarted && !released) prepareVideo(surface)
                    }
                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = syncMediaBounds()
                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        if (playerReady && !closeStarted) resumePosition = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
                        releaseVideo()
                        return true
                    }
                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
                if (video.isAvailable) video.surfaceTexture?.let(::prepareVideo)
            } else {
                decoder = Executors.newSingleThreadExecutor().also { job ->
                    job.execute {
                        val result = runCatching {
                            ImageDecoder.decodeBitmap(ImageDecoder.createSource(activity.contentResolver, uri)) { image, info, _ ->
                                image.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                                val size = info.size
                                val limit = dp(700f).roundToInt().coerceIn(1200, 2200)
                                val largest = max(size.width, size.height)
                                if (largest > limit) {
                                    val s = limit.toDouble() / largest
                                    image.setTargetSize((size.width * s).roundToInt().coerceAtLeast(1),
                                        (size.height * s).roundToInt().coerceAtLeast(1))
                                }
                            }
                        }.getOrNull()
                        activity.runOnUiThread {
                            if (released || closeStarted) {
                                result?.recycle()
                            } else if (result == null) {
                                status.text = "Не удалось открыть фотографию."
                            } else {
                                poster.setImageBitmap(result)
                                syncMediaBounds()
                                status.visibility = View.GONE
                            }
                        }
                    }
                }
            }
        }

        private fun prepareVideo(surfaceTexture: SurfaceTexture) {
            if (closeStarted || released || videoFailed || player != null) return
            val surface = Surface(surfaceTexture)
            // Store both immediately so failure paths can release them.
            videoSurface = surface
            val media = MediaPlayer()
            player = media
            try {
                media.setDataSource(activity, uri)
                media.setSurface(surface)
                media.setAudioAttributes(playbackAttributes)
                media.isLooping = true
                media.setOnVideoSizeChangedListener { m, w, h ->
                    if (m === player && !closeStarted) {
                        videoW = w
                        videoH = h
                        syncMediaBounds()
                    }
                }
                media.setOnPreparedListener { m ->
                    if (m === player && !closeStarted && !released) {
                        playerReady = true
                        if (m.videoWidth > 0 && m.videoHeight > 0) {
                            videoW = m.videoWidth
                            videoH = m.videoHeight
                            syncMediaBounds()
                        }
                        if (resumePosition > 0) {
                            val restored = resumePosition
                            resumePosition = 0
                            runCatching { m.seekTo(restored.toLong(), MediaPlayer.SEEK_CLOSEST) }
                        }
                        updatePlayback()
                        if (!wantedPlay && status.text == "Открываем видео…") status.visibility = View.GONE
                    }
                }
                media.setOnInfoListener { m, what, _ ->
                    if (m === player && !closeStarted && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        poster.visibility = View.GONE
                        status.visibility = View.GONE
                    }
                    false
                }
                media.setOnSeekCompleteListener { m ->
                    if (m === player && !closeStarted && !released) {
                        seekPendingUntil = 0L
                        scheduleTimeline()
                    }
                }
                media.setOnErrorListener { m, _, _ ->
                    if (m === player && !closeStarted) videoError()
                    true
                }
                media.prepareAsync()
            } catch (_: Exception) {
                videoError()
            }
        }

        private fun configureControl(view: Button, glyph: String, description: String, size: Float, action: () -> Unit) {
            view.text = glyph
            view.contentDescription = description
            view.textSize = size
            view.typeface = extraBold
            view.setTextColor(violet)
            view.setAllCaps(false)
            view.gravity = Gravity.CENTER
            view.setPadding(0, 0, 0, 0)
            view.stateListAnimator = null
            view.background = RippleDrawable(ColorStateList.valueOf(0x334E2D87), shape(chip, 12), null)
            view.setOnClickListener { if (!closeStarted) action() }
        }

        private fun touchMedia(event: MotionEvent): Boolean {
            if (closeStarted || released) return true
            if (event.pointerCount > 1) {
                tapGate.multitouch()
                // Return to stable local coordinates before ScaleGestureDetector begins.
                if (dragged) restoreDrag(animated = false)
            }
            scaler.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchPointer = event.getPointerId(0)
                    touchX = event.rawX
                    touchY = event.rawY
                    tapGate.down(touchX, touchY, canDismiss = !viewport.magnified && animator == null && !initialLayout)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount == 1 && !scaler.isInProgress) {
                        val i = event.findPointerIndex(touchPointer)
                        if (i >= 0) {
                            // Screen coordinates remain stable as the card follows this gesture.
                            val x = event.getRawX(i)
                            val y = event.getRawY(i)
                            val down = tapGate.downTravel(x, y)
                            if (down > 0f && !viewport.magnified && shouldAnimate()) {
                                dragged = true
                                val distance = min(dp(62f), down * .35f)
                                card.translationY = target.top + distance
                                dim.alpha = .80f - min(.25f, distance / dp(265f))
                            } else if (dragged && down <= 0f) {
                                restoreDrag(animated = false)
                            }
                            if (tapGate.moved && viewport.magnified) {
                                viewport.pan(x - touchX, y - touchY)
                                applyMediaTransform()
                            }
                            touchX = x
                            touchY = y
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    tapGate.multitouch()
                    if (event.pointerCount > 1) {
                        val index = if (event.actionIndex == 0) 1 else 0
                        touchPointer = event.getPointerId(index)
                        touchX = event.getRawX(index)
                        touchY = event.getRawY(index)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val x = event.rawX
                    val y = event.rawY
                    if (!viewport.magnified && tapGate.dismiss(x, y, dp(50f))) {
                        dragged = false
                        close()
                    } else {
                        val tap = tapGate.up(x, y)
                        if (dragged) restoreDrag(animated = true)
                        if (tap && isVideo && !videoFailed) toggle.performClick()
                    }
                    touchPointer = MotionEvent.INVALID_POINTER_ID
                }
                MotionEvent.ACTION_CANCEL -> {
                    tapGate.cancel()
                    if (dragged) restoreDrag(animated = true)
                    touchPointer = MotionEvent.INVALID_POINTER_ID
                }
            }
            return true
        }

        private fun restoreDrag(animated: Boolean) {
            dragged = false
            if (animated) morph(currentRect(), RectF(target), dim.alpha, .80f, 140) {}
            else applyVisual(target, .80f)
        }

        private fun addTimeline() {
            val panel = timeline ?: return
            val slider = scrub ?: return
            val played = elapsed ?: return
            val left = remaining ?: return
            panel.orientation = LinearLayout.VERTICAL
            panel.isClickable = true // Seeking/long press never forwards a gesture to the media.
            panel.background = shape(Color.parseColor("#E8241D36"), 12)
            panel.setPadding(dp(11f).toInt(), dp(6f).toInt(), dp(11f).toInt(), 0)
            panel.alpha = 0f
            val captions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            listOf(played, left).forEach {
                it.typeface = extraBold
                it.textSize = 13f
                it.setTextColor(Color.parseColor("#EFE7FF"))
                it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                it.gravity = if (it === played) Gravity.START else Gravity.END
                captions.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            panel.addView(captions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            slider.max = PreviewTimeline.STEPS
            slider.isEnabled = false
            slider.contentDescription = "Позиция видео"
            slider.thumbTintList = ColorStateList.valueOf(Color.parseColor("#DCCBFF"))
            slider.progressTintList = ColorStateList.valueOf(Color.parseColor("#BD9EF8"))
            slider.progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#665C7C"))
            val inset = dp(9f).toInt()
            slider.setPadding(inset, 0, inset, 0)
            panel.addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f).toInt()))
            card.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                val margin = dp(10f).toInt()
                marginStart = margin
                marginEnd = margin
                bottomMargin = margin
            })
            renderTimeline(0, 0)
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) {
                    scrubbing = true
                    ui.removeCallbacks(tick)
                }

                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser || closeStarted || released || !playerReady) return
                    val duration = currentDuration()
                    if (duration <= 0) return
                    renderTimeline(PreviewTimeline.position(progress, duration), duration)
                    if (!scrubbing) seekToProgress(progress) // Keyboard and assistive actions.
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    scrubbing = false
                    seekToProgress(bar.progress)
                }
            })
        }

        private fun currentDuration(): Int {
            if (!playerReady) return 0
            return runCatching { player?.duration ?: 0 }.getOrDefault(0).coerceAtLeast(0)
        }

        private fun renderTimeline(position: Int, duration: Int) {
            val slider = scrub ?: return
            val (played, left) = PreviewTimeline.labels(position, duration)
            if (elapsed?.text != played) elapsed?.text = played
            if (remaining?.text != left) remaining?.text = left
            if (!scrubbing) slider.progress = PreviewTimeline.progress(position, duration)
            slider.isEnabled = duration > 0 && !closeStarted && !videoFailed
            val description = if (duration > 0) "Прошло $played. Осталось ${left.removePrefix("−")}" else "Длительность неизвестна"
            if (slider.stateDescription != description) slider.stateDescription = description
        }

        private fun refreshTimeline(): Boolean {
            val active = player ?: return false
            if (!isVideo || !playerReady || released || closeStarted || videoFailed || !dialog.isShowing ||
                timeline?.isShown != true || scrubbing) return false
            if (SystemClock.uptimeMillis() >= seekPendingUntil) {
                renderTimeline(runCatching { active.currentPosition }.getOrDefault(0), currentDuration())
            }
            return runCatching { active.isPlaying }.getOrDefault(false) || SystemClock.uptimeMillis() < seekPendingUntil
        }

        private fun scheduleTimeline() {
            ui.removeCallbacks(tick)
            if (refreshTimeline()) ui.postDelayed(tick, 250)
        }

        private fun seekToProgress(progress: Int) {
            val active = player ?: return
            val duration = currentDuration()
            if (released || closeStarted || videoFailed || duration <= 0) return
            val position = PreviewTimeline.position(progress, duration)
            val applied = runCatching { active.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST) }.isSuccess
            seekPendingUntil = if (applied) SystemClock.uptimeMillis() + 750 else 0
            if (applied) renderTimeline(position, duration)
            scheduleTimeline()
        }

        private fun readVideoDescription() {
            decoder = Executors.newSingleThreadExecutor().also { job ->
                job.execute {
                    val reader = MediaMetadataRetriever()
                    val result = try {
                        reader.setDataSource(activity, uri)
                        val w = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        val h = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        val r = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        intArrayOf(w, h, r)
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatching { reader.release() }
                    }
                    activity.runOnUiThread {
                        if (!released && !closeStarted && result != null) {
                            metadataW = result[0]
                            metadataH = result[1]
                            metadataRotation = result[2]
                            syncMediaBounds()
                        }
                    }
                }
            }
        }

        private fun displayVideoSize(): Pair<Int, Int> {
            if (metadataW > 0 && metadataH > 0 && metadataW != metadataH && metadataRotation % 180 != 0) {
                // Display orientation from file metadata, but retain real display dimensions
                // if MediaPlayer already reports them (e.g. video with rotation matrix).
                val rawRatio = metadataW.toDouble() / metadataH
                val reported = if (videoW > 0 && videoH > 0) videoW.toDouble() / videoH else rawRatio
                if (abs(reported - rawRatio) <= abs(reported - 1 / rawRatio)) {
                    return metadataH to metadataW
                }
            }
            return if (videoW > 0 && videoH > 0) videoW to videoH else metadataW to metadataH
        }

        private fun syncMediaBounds() {
            val video = texture
            val photo = poster.drawable
            val (mw, mh) = if (isVideo && !videoFailed) displayVideoSize()
                else (photo?.intrinsicWidth ?: 0) to (photo?.intrinsicHeight ?: 0)
            val w = video?.width ?: poster.width
            val h = video?.height ?: poster.height
            viewport.setBounds(w.toFloat(), h.toFloat(), mw.toFloat(), mh.toFloat())
            applyMediaTransform()
            syncRotateControl()
        }

        private fun applyMediaTransform() {
            if (viewport.fitScale <= 0f) return
            val video = texture
            if (video != null && video.width > 0 && video.height > 0) {
                matrix.setScale(
                    viewport.fittedWidth * viewport.zoom / video.width,
                    viewport.fittedHeight * viewport.zoom / video.height,
                    video.width / 2f, video.height / 2f,
                )
                matrix.postTranslate(viewport.x, viewport.y)
                video.setTransform(matrix)
            }
            // The decoded photo or pending video poster stays aspect-fit in the same viewport.
            val image = poster.drawable
            if (image != null && image.intrinsicWidth > 0 && image.intrinsicHeight > 0 && poster.width > 0 && poster.height > 0) {
                val base = min(poster.width.toFloat() / image.intrinsicWidth, poster.height.toFloat() / image.intrinsicHeight)
                val scale = base * viewport.zoom
                matrix.setScale(scale, scale)
                matrix.postTranslate((poster.width - image.intrinsicWidth * scale) / 2 + viewport.x,
                    (poster.height - image.intrinsicHeight * scale) / 2 + viewport.y)
                poster.imageMatrix = matrix
            }
            resetZoom.visibility = if (viewport.magnified) View.VISIBLE else View.GONE
            val params = rotate.layoutParams as? FrameLayout.LayoutParams
            val margin = dp(if (viewport.magnified) 64f else 10f).toInt()
            if (params != null && params.marginStart != margin) {
                params.marginStart = margin
                rotate.layoutParams = params
            }
        }

        private fun syncRotateControl() {
            val (w, h) = displayVideoSize()
            val portrait = activity.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
            val screenWidth = activity.resources.configuration.smallestScreenWidthDp
            val canRotate = !activity.isInMultiWindowMode && screenWidth < 600
            rotate.visibility = if (isVideo && !videoFailed && w > h && h > 0 && canRotate &&
                (portrait || restoreOrientation != null)) View.VISIBLE else View.GONE
            rotate.contentDescription = if (restoreOrientation != null) "Вернуть ориентацию телефона" else "Альбомный режим"
        }

        private fun toggleLandscape() {
            if (closeStarted || released) return
            val prior = restoreOrientation
            if (prior == null) {
                restoreOrientation = activity.requestedOrientation
                try {
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } catch (_: RuntimeException) {
                    restoreOrientation = null
                }
            } else {
                restorePreviousOrientation()
            }
            syncRotateControl()
        }

        private fun restorePreviousOrientation() {
            val prior = restoreOrientation ?: return
            restoreOrientation = null
            if (!activity.isFinishing && !activity.isDestroyed) runCatching { activity.requestedOrientation = prior }
        }

        private fun requestAudioFocus(): Boolean {
            if (audioGranted) return true
            if (awaitingFocusGain || audioRequest != null || released || closeStarted) return false
            val manager = audio ?: return false
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(audioListener, Handler(Looper.getMainLooper()))
                .build()
            audioRequest = request
            audioGranted = runCatching { manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
                .getOrDefault(false)
            if (!audioGranted) audioRequest = null
            return audioGranted
        }

        private fun releaseAudioFocus() {
            val request = audioRequest
            audioRequest = null
            audioGranted = false
            awaitingFocusGain = false
            if (request != null) runCatching { audio?.abandonAudioFocusRequest(request) }
        }

        private fun updatePlayback() {
            val m = player
            var playing = false
            if (m != null && playerReady) {
                try {
                    val canPlay = wantedPlay && (audioGranted || requestAudioFocus())
                    if (canPlay && !m.isPlaying) m.start()
                    else if (!canPlay && m.isPlaying) m.pause()
                    playing = canPlay
                    if (!canPlay && wantedPlay && !awaitingFocusGain) {
                        wantedPlay = false
                        status.text = "Звук занят. Коснитесь видео, чтобы продолжить."
                        status.visibility = View.VISIBLE
                    } else if (canPlay && status.text != "Открываем видео…") {
                        status.visibility = View.GONE
                    }
                } catch (_: IllegalStateException) {
                    videoError()
                    return
                }
            }
            toggle.contentDescription = if (wantedPlay) "Видео. Пауза" else "Видео. Воспроизвести"
            toggle.stateDescription = when {
                playing -> "Воспроизводится"
                wantedPlay && !playerReady -> "Загрузка"
                else -> "На паузе"
            }
            scheduleTimeline()
        }

        private fun videoError() {
            videoFailed = true
            releaseVideo()
            releaseAudioFocus()
            toggle.contentDescription = "Видео недоступно"
            poster.visibility = View.VISIBLE
            status.text = "Не удалось открыть видео."
            status.visibility = View.VISIBLE
            renderTimeline(0, 0)
            syncMediaBounds()
        }

        private fun releaseVideo() {
            ui.removeCallbacks(tick)
            seekPendingUntil = 0L
            scrubbing = false
            val m = player
            player = null
            playerReady = false
            if (m != null) {
                runCatching { m.setOnPreparedListener(null) }
                runCatching { m.setOnErrorListener(null) }
                runCatching { m.setOnInfoListener(null) }
                runCatching { m.setOnSeekCompleteListener(null) }
                runCatching { m.setOnVideoSizeChangedListener(null) }
                runCatching { m.release() }
            }
            videoSurface?.release()
            videoSurface = null
        }

        private fun cancelAnimation() {
            animator?.removeAllListeners()
            animator?.removeAllUpdateListeners()
            animator?.cancel()
            animator = null
        }

        private fun removeWatcher() {
            val watcher = layoutWatcher
            layoutWatcher = null
            if (watcher != null && root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(watcher)
        }

        private fun close() {
            if (closeStarted || released) return
            closeStarted = true
            // Pause immediately, preserve the last frame for the visual exit, and free the
            // player and surface once the modal is gone. Backgrounding bypasses the exit.
            wantedPlay = false
            if (playerReady) runCatching { player?.pause() }
            releaseAudioFocus()
            ui.removeCallbacks(tick)
            timeline?.alpha = 0f
            exit.alpha = 0f
            resetZoom.alpha = 0f
            rotate.alpha = 0f
            if (initialLayout || activity.isFinishing || activity.isDestroyed) {
                dismissNow()
                return
            }
            val from = currentRect()
            val fallback = sourceOnScreen.takeIf { sourceOrientation == activity.resources.configuration.orientation }
            val near = inRoot(thumbBounds() ?: fallback) ?: RectF(from)
            morph(from, near, dim.alpha, 0f, 205, ::dismissNow)
        }

        private fun dismissNow() {
            dialog.dismiss()
            clear()
        }

        private fun clear() {
            if (released) return
            released = true
            cancelAnimation()
            removeWatcher()
            unregisterBack?.invoke()
            unregisterBack = null
            decoder?.shutdownNow()
            decoder = null
            releaseVideo()
            releaseAudioFocus()
            restorePreviousOrientation()
            texture?.surfaceTextureListener = null
            poster.setImageDrawable(null)
            activity.application.unregisterActivityLifecycleCallbacks(this)
            if (open[activity] === this) open.remove(activity)
        }

        override fun onActivityPaused(a: Activity) { if (a === activity) dismissNow() }
        override fun onActivityStopped(a: Activity) { if (a === activity) dismissNow() }
        override fun onActivityDestroyed(a: Activity) { if (a === activity) dismissNow() }
        override fun onActivityCreated(a: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(a: Activity) = Unit
        override fun onActivityResumed(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, state: Bundle) = Unit

        private fun dp(value: Float): Float = value * activity.resources.displayMetrics.density
        private fun fill() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        private fun shape(fill: Int, radius: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius.toFloat())
        }
    }

    @TargetApi(33)
    private object Back33 {
        fun register(dialog: Dialog, close: () -> Unit): () -> Unit {
            val dispatcher = dialog.onBackInvokedDispatcher
            val callback = android.window.OnBackInvokedCallback { close() }
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            return { dispatcher.unregisterOnBackInvokedCallback(callback) }
        }
    }
}
