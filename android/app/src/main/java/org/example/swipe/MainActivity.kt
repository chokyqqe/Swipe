package org.example.swipe

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity() {
    companion object { private const val PERMISSIONS = 11; private const val TRASH = 12 }
    private enum class Filter(val nameRu: String) {
        ALL("Все"), PHOTO("Фото"), VIDEO("Видео"), SCREEN("Скриншоты")
    }
    private lateinit var root: FrameLayout
    private val look by lazy { SwipeLook(this) }
    private var viewport: ScrollView? = null
    private var fixed: FixedGallery? = null
    private var displayedKey: String? = null
    private var currentCard: GalleryItem? = null
    private var cardSignal = CancellationSignal()
    private var sortMode = SortMode.DATE
    private var ascending = false
    private var shuffleSeed = 0L
    private var album: String? = null
    private var orderingInput: List<GalleryItem>? = null
    private var orderingSignature: List<Any?> = emptyList()
    private var orderingResult = emptyList<GalleryItem>()

    private var metrics = SwipeLayoutMetrics.measure(320, 560, 1f)
    private var guideOpen = false
    private var transitioning = false
    private var motionToken = 0
    private lateinit var source: MediaSource
    private lateinit var review: ReviewState
    private val prefs by lazy { getSharedPreferences("swipe_local", MODE_PRIVATE) }
    private val worker = Executors.newSingleThreadExecutor()
    private val previews = Executors.newFixedThreadPool(2)
    private val handler = Handler(Looper.getMainLooper())
    private var listSignal = CancellationSignal()
    private var previewSignal = CancellationSignal()
    private var items = emptyList<GalleryItem>()
    private var focus: String? = null
    private var filter = Filter.ALL
    private var showQueue = false
    private var queuePage = 0
    private var loading = false
    private var listError = false
    private var notice: String? = null
    private var pendingIds: ArrayList<String>? = null
    private var preparing = false
    private var observerOn = false
    private val refresh = Runnable { if (!isFinishing && pendingIds == null && !preparing) load() }
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(refresh)
            handler.postDelayed(refresh, 220)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        source = MediaSource(applicationContext)
        review = ReviewState.restore(prefs.getString("review", null))
        filter = Filter.entries.firstOrNull { it.name == prefs.getString("filter", null) } ?: Filter.ALL
        sortMode = SortMode.entries.firstOrNull { it.name == prefs.getString("sort_mode", null) } ?: SortMode.DATE
        ascending = prefs.getBoolean("sort_ascending", false)
        shuffleSeed = prefs.getLong("shuffle_seed", 829437L)
        album = prefs.getString("album", null)
        showQueue = savedInstanceState?.getBoolean("queue") ?: false
        pendingIds = savedInstanceState?.getStringArrayList("pending")

        root = FrameLayout(this).apply {
            background = look.shaded(look.bg, look.bgShade)
            setOnApplyWindowInsetsListener { v, applied ->
                val system = applied.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val gesture = applied.getInsets(WindowInsets.Type.mandatorySystemGestures())
                val waterfall = applied.displayCutout?.waterfallInsets
                val left = maxOf(dp(24), maxOf(system.left, gesture.left, waterfall?.left ?: 0) + dp(12))
                val right = maxOf(dp(24), maxOf(system.right, gesture.right, waterfall?.right ?: 0) + dp(12))
                val top = maxOf(system.top, waterfall?.top ?: 0) + dp(10)
                val bottom = maxOf(system.bottom, gesture.bottom, waterfall?.bottom ?: 0) + dp(12)
                if (left != v.paddingLeft || right != v.paddingRight || top != v.paddingTop || bottom != v.paddingBottom) {
                    v.setPadding(left, top, right, bottom)
                    v.post { if (!isDestroyed) render() }
                }
                applied
            }
            setPadding(dp(24), dp(10), dp(24), dp(12))
            addOnLayoutChangeListener { v, l, t, r, b, oldL, oldT, oldR, oldB ->
                if (r - l != oldR - oldL || b - t != oldB - oldT) {
                    v.post { if (!isDestroyed) render() }
                }
            }
        }
        // No WindowInsetsController access before DecorView exists on all devices.
        setContentView(root)
        root.requestApplyInsets()
        render()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::root.isInitialized) root.post { if (!isDestroyed) render() }
    }

    override fun onResume() {
        super.onResume()
        registerMediaObserverIfAllowed()
        if (pendingIds == null && !preparing) load(clear = !allMedia())
        root.post {
            if (!prefs.getBoolean("swipe_design_guide_seen", false) && pendingIds == null && !preparing) openGuide()
        }
    }

    private fun registerMediaObserverIfAllowed() {
        if (observerOn || !mediaAccess()) return
        // The observer is optional. Providers can reject registration despite a partial grant.
        observerOn = try {
            contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        if (observerOn) {
            runCatching { contentResolver.unregisterContentObserver(observer) }
            observerOn = false
        }
        super.onPause()
    }

    override fun onDestroy() {
        listSignal.cancel()
        previewSignal.cancel()
        cardSignal.cancel()
        worker.shutdownNow(); previews.shutdownNow()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("queue", showQueue)
        pendingIds?.let { outState.putStringArrayList("pending", it) }
        super.onSaveInstanceState(outState)
    }

    private fun has(p: String) = checkSelfPermission(p) == PERMISSION_GRANTED
    private fun allMedia() = if (Build.VERSION.SDK_INT >= 33) has(Manifest.permission.READ_MEDIA_IMAGES) &&
        has(Manifest.permission.READ_MEDIA_VIDEO) else has(Manifest.permission.READ_EXTERNAL_STORAGE)
    private fun mediaAccess() = if (Build.VERSION.SDK_INT >= 33) has(Manifest.permission.READ_MEDIA_IMAGES) ||
        has(Manifest.permission.READ_MEDIA_VIDEO) ||
        (Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        else has(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun chooseAccess() {
        val permissions = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        requestPermissions(permissions, PERMISSIONS)
    }

    override fun onRequestPermissionsResult(rc: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(rc, permissions, grantResults)
        if (rc == PERMISSIONS) {
            registerMediaObserverIfAllowed()
            load(clear = true)
        }
    }

    @Deprecated("Android system confirmation is delivered through Activity result")
    override fun onActivityResult(rc: Int, result: Int, data: Intent?) {
        super.onActivityResult(rc, result, data)
        if (rc != TRASH) return
        val exactIds = pendingIds.orEmpty()
        pendingIds = null
        if (result == RESULT_OK) {
            val count = review.confirmDeleted(exactIds)
            save()
            notice = if (count > 0) "Перенесено в корзину Android: $count" else "Операция Android завершена."
        } else notice = "Перенос отменён. Очередь сохранена."
        load(clear = true)
    }

    private fun save() {
        prefs.edit().putString("review", review.snapshot()).putString("filter", filter.name)
            .putString("sort_mode", sortMode.name).putBoolean("sort_ascending", ascending)
            .putLong("shuffle_seed", shuffleSeed).putString("album", album).apply()
    }

    private fun load(clear: Boolean = false) {
        listSignal.cancel()
        val signal = CancellationSignal().also { listSignal = it }
        listError = false
        if (clear || !mediaAccess()) items = emptyList()
        loading = mediaAccess()
        render()
        if (!loading) return
        worker.execute {
            val result = runCatching { source.list(signal) }
            handler.post {
                if (signal.isCanceled || isFinishing || isDestroyed) return@post
                loading = false
                listError = result.isFailure
                items = result.getOrDefault(emptyList())
                render()
            }
        }
    }

    private fun dp(value: Int) = look.dp(value)
    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.gap(n: Int = 9) {
        addView(View(this@MainActivity), if (orientation == LinearLayout.VERTICAL)
            LinearLayout.LayoutParams(1, dp(n)) else LinearLayout.LayoutParams(dp(n), 1))
    }
    private fun LinearLayout.addWeighted(view: View, ratio: Float = 1f) =
        addView(view, LinearLayout.LayoutParams(0, -2, ratio))
    private fun addCentered(block: View, width: Int, parent: LinearLayout) =
        parent.addView(block, LinearLayout.LayoutParams(width, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
    private fun subtitle(s: String, size: Float = 14f) = look.text(s, size, look.muted)
    private fun captionBox(s: String) = subtitle(s).apply {
        background = look.solid(look.lifted, 14); look.inset(this, 12, 9)
    }
    private fun date(item: GalleryItem): String = MediaLabels.date(item.takenAtMillis, item.addedAtSeconds)
    private fun visible(): List<GalleryItem> {
        val order = listOf(filter, album, sortMode, ascending, shuffleSeed)
        if (orderingInput !== items || orderingSignature != order) {
            val subset = items.filter { item ->
                (album == null || item.album == album) && when (filter) {
                    Filter.ALL -> true; Filter.PHOTO -> !item.isVideo; Filter.VIDEO -> item.isVideo
                    Filter.SCREEN -> item.screenshot
                }
            }
            orderingResult = sortGallery(subset, sortMode, ascending, shuffleSeed)
            orderingInput = items
            orderingSignature = order
        }
        return orderingResult
    }
    private fun openGuide() {
        if (guideOpen || isFinishing || isDestroyed) return
        guideOpen = true
        SwipeOnboarding.show(this) {
            guideOpen = false
            prefs.edit().putBoolean("swipe_design_guide_seen", true).apply()
        }
    }

    private fun render() {
        if (isDestroyed || isFinishing) return
        motionToken++
        transitioning = false
        val density = resources.displayMetrics.density
        val widthPx = (root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - root.paddingLeft - root.paddingRight
        val heightPx = (root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) - root.paddingTop - root.paddingBottom
        val usableW = (widthPx / density).toInt().coerceAtLeast(1)
        val usableH = (heightPx / density).toInt().coerceAtLeast(1)
        if (mediaAccess() && !showQueue) {
            bindFixedGallery(usableW, usableH)
            return
        }
        fixed = null; currentCard = null; displayedKey = null
        cardSignal.cancel()
        previewSignal.cancel()
        previewSignal = CancellationSignal()
        metrics = SwipeLayoutMetrics.measure(usableW, usableH, resources.configuration.fontScale)
        val priorY = viewport?.scrollY ?: 0
        root.removeAllViews()
        val outer = col()
        root.addView(outer, FrameLayout.LayoutParams(dp(minOf(usableW, 720)), -1, Gravity.CENTER_HORIZONTAL))
        val working = pendingIds != null || preparing
        val n = review.queuedIds().size
        val header = row().apply {
            val brand = col().apply {
                addView(look.tag(if (showQueue) "ПРОВЕРКА ПЕРЕД УДАЛЕНИЕМ" else "ЛИЧНАЯ МЕДИАТЕКА"))
                gap(4)
                addView(look.text(if (showQueue) "Очередь" else "Галерея", 32f, heading = true).apply { letterSpacing = -.03f })
            }
            addWeighted(brand)
            gap(5)
            addView(look.action(if (showQueue) "‹ Назад" else "?", !working, SwipeTone.BARE) {
                if (showQueue) goToGallery() else openGuide()
            }.apply { if (!showQueue) contentDescription = "Как пользоваться" })
        }
        outer.addView(header)
        outer.gap(if (showQueue) 10 else 18)
        val scroller = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        viewport = scroller
        outer.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        val body = col()
        scroller.addView(body, FrameLayout.LayoutParams(-1, -2))
        if (!mediaAccess()) {
            renderAccess(body)
            return
        }
        if (!allMedia()) {
            body.addView(look.action("Ограниченный доступ · изменить", !working, SwipeTone.QUIET) {
                if (Build.VERSION.SDK_INT >= 34) chooseAccess() else appSettings()
            })
            body.gap(7)
        }
        notice?.let { body.addView(captionBox(it)); body.gap(8) }
        if (working) {
            body.addView(captionBox(if (preparing) "Проверяем выбранные файлы…" else "Ожидаем подтверждение Android…"))
            body.gap(8)
        }
        val available = showQueueUi(body, working)
        body.gap(8)
        outer.gap(5)
        if (n > 0) {
            val subtitleVisible = usableH > 500 && resources.configuration.fontScale < 1.3f
            outer.addView(look.action("В корзину Android · ${minOf(available.size, 100)}",
                available.isNotEmpty() && !working, SwipeTone.QUEUE) { prepareTrash(available.take(100)) })
            if (subtitleVisible) {
                outer.gap(5)
                outer.addView(subtitle("Только после системного подтверждения", 12f).apply { gravity = Gravity.CENTER })
            }
            outer.gap(7)
        }
        outer.addView(look.tabs(
            look.action("Галерея", !working, SwipeTone.TAB) { goToGallery() },
            look.action("Очередь · $n", tone = SwipeTone.SELECTED_TAB) {}.apply {
                isClickable = false; isSelected = true; contentDescription = "Очередь, текущая вкладка, файлов: $n"
            },
        ))
        if (priorY > 0) scroller.post { scroller.scrollTo(0, priorY) }
    }

    private fun goToGallery() {
        if (pendingIds != null || preparing) return
        showQueue = false; notice = null; viewport?.scrollTo(0, 0); render()
    }

    @Deprecated("Native modal windows consume Back before the activity; MainActivity returns from Queue first.")
    override fun onBackPressed() {
        if (pendingIds != null || preparing) return
        if (showQueue) goToGallery() else super.onBackPressed()
    }

    private fun bindFixedGallery(usableW: Int, usableH: Int) {
        val spec = FixedGallerySpec.from(usableW, usableH, resources.configuration.fontScale)
        var rebuilt = false
        val g = fixed?.takeIf { it.spec == spec } ?: FixedGallery(
            this, look, spec, ::showSort, ::openGuide, {
                if (!transitioning && pendingIds == null && !preparing) {
                    showQueue = true; queuePage = 0; notice = null; render()
                }
            }, ::undo, {
                val card = currentCard; val view = fixed?.media
                if (card != null && view != null) decide(card, ReviewDecision.QUEUE_DELETE, view)
            }, {
                val card = currentCard; val view = fixed?.media
                if (card != null && view != null) decide(card, ReviewDecision.KEEP, view)
            },
        ).also { next ->
            viewport = null; fixed = next; root.removeAllViews()
            root.addView(next.root, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
            next.media.setOnClickListener {
                val card = currentCard
                if (fixed === next && card != null && !transitioning && pendingIds == null && !preparing)
                    QueueMediaPreview.show(this, next.image, card.uri, card.isVideo)
            }
            next.media.setOnTouchListener { v, event ->
                val card = currentCard
                if (transitioning || pendingIds != null || preparing || card == null) false
                else swipe(v, next.image, next.cue, card, event)
            }
            rebuilt = true
        }
        val desiredW = dp(minOf(usableW, spec.maxWidthDp))
        if (g.root.layoutParams.width != desiredW) g.root.layoutParams = g.root.layoutParams.apply { width = desiredW }
        val subset = visible()
        val reviewed = subset.count { review.decision(it.key) != null }
        val card = subset.firstOrNull { it.key == focus && review.decision(it.key) == null }
            ?: subset.firstOrNull { review.decision(it.key) == null }
        currentCard = card
        val n = review.queuedIds().size
        val working = pendingIds != null || preparing
        val meta = notice ?: if (card == null) "" else "Коснитесь для просмотра · свайп для решения"
        val dateText = card?.let(::date) ?: "Галерея"
        g.bind(dateText, meta, subset.size, reviewed, n, card != null && !working, review.undoDepth > 0 && !working, working)
        if (card == null) {
            if (displayedKey != null || rebuilt) { gesture.cancel(); gestureKey = null; g.resetCard() }
            displayedKey = null
            g.placeholder.text = when {
                loading -> "Загружаем галерею…"
                listError -> "Не удалось открыть галерею. Откройте «Сортировка», чтобы обновить."
                subset.isEmpty() -> "Нет файлов для выбранных условий"
                else -> "Все карточки просмотрены"
            }
            return
        }
        if (rebuilt || displayedKey != card.key) {
            displayedKey = card.key
            cardSignal.cancel()
            cardSignal = CancellationSignal()
            val signal = cardSignal
            gesture.cancel(); gestureKey = null; g.resetCard()
            g.placeholder.text = "Загрузка…"
            g.showMedia(
                isVideo = card.isVideo,
                duration = if (card.isVideo) MediaLabels.duration(card.durationMillis) else null,
            )
            g.media.post { if (!signal.isCanceled && fixed === g) decodeCard(g, card, signal) }
        }
    }

    private data class CardBitmap(val bitmap: android.graphics.Bitmap, val small: Boolean, val fit: Boolean)
    private fun decodeCard(g: FixedGallery, item: GalleryItem, signal: CancellationSignal) {
        val w = maxOf(g.media.width, dp(160))
        val h = maxOf(g.media.height, dp(140))
        previews.execute {
            if (signal.isCanceled) return@execute
            val result = runCatching {
                if (item.isVideo) {
                    val bm = source.thumb(item, maxOf(w,h).coerceAtMost(1440), signal)
                    val ow = item.widthPx ?: bm.width
                    val oh = item.heightPx ?: bm.height
                    CardBitmap(bm, maxOf(ow, oh) < 420 || minOf(ow, oh) < 135, false)
                } else {
                    var tiny = false
                    val src = android.graphics.ImageDecoder.createSource(contentResolver, item.uri)
                    val bm = android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                        val sw = info.size.width.coerceAtLeast(1)
                        val sh = info.size.height.coerceAtLeast(1)
                        tiny = maxOf(sw, sh) < 420 || minOf(sw, sh) < 135
                        val displayScale = if (item.screenshot || tiny)
                            minOf(w.toDouble() / sw, h.toDouble() / sh) else maxOf(w.toDouble() / sw, h.toDouble() / sh)
                        val longLimit = 2160.0 / maxOf(sw, sh)
                        val pixels = kotlin.math.sqrt(3_500_000.0 / (sw.toDouble() * sh))
                        val step = minOf(1.0, displayScale, longLimit, pixels)
                        decoder.setTargetSize((sw * step).toInt().coerceAtLeast(1), (sh * step).toInt().coerceAtLeast(1))
                        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                    CardBitmap(bm, tiny, item.screenshot)
                }
            }.getOrElse {
                if (signal.isCanceled) null else runCatching {
                    CardBitmap(source.thumb(item, maxOf(w,h).coerceAtMost(720), signal), true, true)
                }.getOrNull()
            }
            handler.post {
                if (isDestroyed || signal.isCanceled || fixed !== g || displayedKey != item.key) return@post
                if (result == null) {
                    g.placeholder.text = "Не удалось открыть файл"
                } else {
                    g.image.scaleType = when {
                        result.small -> ImageView.ScaleType.CENTER_INSIDE
                        result.fit -> ImageView.ScaleType.FIT_CENTER
                        else -> ImageView.ScaleType.CENTER_CROP
                    }
                    g.image.setImageBitmap(result.bitmap)
                    g.placeholder.visibility = View.GONE
                }
            }
        }
    }

    private fun showSort() {
        if (transitioning || pendingIds != null || preparing || isFinishing) return
        val modal = android.app.Dialog(this)
        val panel = col().apply {
            background = look.solid(look.surface, 29, look.stroke)
            look.inset(this, 18, 15)
        }
        panel.addView(row().apply {
            addWeighted(col().apply {
                addView(look.tag("НАСТРОЙКА ГАЛЕРЕИ"))
                gap(5)
                addView(look.text("Сортировка", 26f, heading = true).apply { letterSpacing = -.025f })
            })
            gap(6)
            addView(look.action("×", tone = SwipeTone.QUIET) { modal.dismiss() }.apply {
                contentDescription = "Закрыть сортировку"; minimumWidth = dp(48); textSize = 22f
            })
        })
        panel.gap(13)
        val options = col()
        val scroller = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(options) }
        panel.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        fun apply(close: Boolean = true, edit: () -> Unit) {
            edit(); focus = null; notice = null; save()
            if (close) modal.dismiss()
            render()
        }
        fun choice(label: String, chosen: Boolean = false, action: () -> Unit) {
            options.addView(look.action(label, tone = if (chosen) SwipeTone.SELECTED_TAB else SwipeTone.BARE, onClick = action).apply {
                text = if (chosen) "✓   $label" else "      $label"
                contentDescription = if (chosen) "$label, выбрано" else label
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                isSelected = chosen
            })
            options.gap(2)
        }
        fun order(label: String, mode: SortMode, asc: Boolean) =
            choice(label, sortMode == mode && ascending == asc) { apply { sortMode = mode; ascending = asc } }
        options.addView(look.tag("ПОРЯДОК КАРТОЧЕК")); options.gap(4)
        order("По дате · сначала новые", SortMode.DATE, false)
        order("По дате · сначала старые", SortMode.DATE, true)
        order("По размеру · сначала крупные", SortMode.SIZE, false)
        order("По размеру · сначала маленькие", SortMode.SIZE, true)
        order("По типу: фото и видео", SortMode.TYPE, true)
        order("По папкам и альбомам", SortMode.CATEGORY, true)
        choice("Перемешать", sortMode == SortMode.RANDOM) {
            apply { sortMode = SortMode.RANDOM; shuffleSeed = kotlin.random.Random.nextLong() }
        }
        options.gap(5); options.addView(look.tag("ФИЛЬТР")); options.gap(4)
        Filter.entries.forEach { next ->
            choice(next.nameRu, filter == next) { apply { filter = next } }
        }
        val albums = items.mapNotNull { it.album }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        if (albums.isNotEmpty()) {
            options.gap(5); options.addView(look.tag("ПАПКА ИЛИ АЛЬБОМ")); options.gap(4)
            choice("Все папки", album == null) { apply { album = null } }
            for (next in (listOfNotNull(album) + albums).distinct().take(120)) {
                choice(next.take(92), album == next) { apply { album = next } }
            }
            if (albums.size > 120) options.addView(subtitle("Показаны первые 120 папок. Сортировка по папкам учитывает все доступные файлы."))
        }
        if (!allMedia()) choice("Изменить доступ к галерее") {
            modal.dismiss()
            if (Build.VERSION.SDK_INT >= 34) chooseAccess() else appSettings()
        }
        choice("Обновить галерею") { modal.dismiss(); load(clear = false) }
        modal.setContentView(panel)
        modal.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        modal.show()
        modal.window?.setLayout(
            minOf(resources.displayMetrics.widthPixels - dp(28), dp(580)).coerceAtLeast(dp(160)),
            (resources.displayMetrics.heightPixels * .84f).toInt().coerceAtLeast(dp(160)),
        )
    }

    private fun renderAccess(body: LinearLayout) {
        val panel = col().apply {
            background = look.shaded(look.surface, look.lifted, radius = 24, line = look.stroke)
            look.inset(this, 18, 17)
        }
        panel.addView(look.tag("ЛОКАЛЬНАЯ МЕДИАТЕКА"))
        panel.gap(8)
        panel.addView(look.text("Нужен доступ к фото и видео", 26f, heading = true))
        panel.gap(8)
        panel.addView(subtitle("В галерее будут видны только разрешённые файлы. Свайп ничего не удаляет; отправку в корзину всегда подтверждает Android.", 16f))
        panel.gap(16)
        panel.addView(look.action("Разрешить доступ", tone = SwipeTone.PRIMARY) { chooseAccess() })
        panel.gap(6)
        panel.addView(look.action("Настройки приложения", tone = SwipeTone.NORMAL) { appSettings() })
        body.addView(panel)
    }

    private fun appSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private val gesture = CardGesture()
    private var gestureKey: String? = null
    private var downX = 0f
    private var downY = 0f
    private fun swipe(v: View, iv: ImageView, cue: TextView, item: GalleryItem, e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x; downY = e.y; gestureKey = item.key
            gesture.begin(ViewConfiguration.get(this).scaledTouchSlop.toFloat())
            v.isPressed = true
            return true
        }
        if (gestureKey != item.key) {
            v.isPressed = false
            return true
        }
        val dx = e.x - downX
        val dy = e.y - downY
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.historySize) gesture.move(e.getHistoricalX(i) - downX, e.getHistoricalY(i) - downY)
                gesture.move(dx, dy)
                if (gesture.dragging) {
                    v.isPressed = false
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    if (look.motion) {
                        iv.translationX = dx.coerceIn(-v.width * .24f, v.width * .24f)
                        iv.rotation = (dx / dp(32)).coerceIn(-7f, 7f)
                    }
                    cue.apply {
                        visibility = View.VISIBLE
                        text = if (dx < 0) "×  На удаление" else "✓  Оставить"
                        setTextColor(if (dx < 0) look.queue else look.keep)
                        background = look.solid(if (dx < 0) look.queuePanel else look.keepPanel, 28)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                v.parent?.requestDisallowInterceptTouchEvent(false)
                v.isPressed = false
                cue.visibility = View.GONE
                gestureKey = null
                when (gesture.release(dx, dy, dp(48).toFloat())) {
                    CardGesture.Release.LEFT -> {
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        decide(item, ReviewDecision.QUEUE_DELETE, v)
                    }
                    CardGesture.Release.RIGHT -> {
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        decide(item, ReviewDecision.KEEP, v)
                    }
                    CardGesture.Release.TAP -> { resetSwipe(iv); v.performClick() }
                    CardGesture.Release.NONE -> resetSwipe(iv)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                gesture.cancel(); gestureKey = null
                v.isPressed = false; cue.visibility = View.GONE
                v.parent?.requestDisallowInterceptTouchEvent(false); resetSwipe(iv)
            }
        }
        return true
    }

    private fun resetSwipe(iv: ImageView) {
        if (look.motion) iv.animate().translationX(0f).rotation(0f).setDuration(130).start()
        else { iv.translationX = 0f; iv.rotation = 0f }
    }

    private fun requestThumb(item: GalleryItem, view: ImageView, size: Int, signal: CancellationSignal, indicator: TextView? = null) {
        previews.execute {
            if (signal.isCanceled) return@execute
            val thumb = runCatching { source.thumb(item, size, signal) }.getOrNull()
            handler.post {
                if (signal.isCanceled || isDestroyed || !view.isAttachedToWindow) return@post
                if (thumb != null) {
                    view.setImageBitmap(thumb); indicator?.visibility = View.GONE
                    if (indicator != null && look.motion) {
                        view.alpha = .6f
                        view.animate().alpha(1f).setDuration(170L).start()
                    } else view.alpha = 1f
                }
                else indicator?.text = "Не удалось открыть файл"
            }
        }
    }

    private fun decide(item: GalleryItem, decision: ReviewDecision, card: View) {
        if (pendingIds != null || preparing || transitioning || !items.any { it.key == item.key }) return
        if (!review.review(item.key, decision)) return
        // Commit once before moving the card: rotation/close cannot lose or duplicate a decision.
        save(); focus = null; notice = null
        if (!look.motion || !card.isAttachedToWindow || card.width == 0) { render(); return }
        transitioning = true
        val token = ++motionToken
        val exit = card.width * if (decision == ReviewDecision.QUEUE_DELETE) -.26f else .26f
        val rotation = if (decision == ReviewDecision.QUEUE_DELETE) -6f else 6f
        card.animate().translationX(exit).rotation(rotation).alpha(.2f).setDuration(165L)
            .withEndAction { if (!isDestroyed && token == motionToken) render() }.start()
        handler.postDelayed({ if (!isDestroyed && token == motionToken) render() }, 230L)
    }

    private fun undo() {
        if (pendingIds != null || preparing || transitioning) return
        focus = review.undo()
        if (focus != null) { save(); notice = "Последнее решение отменено."; render() }
    }

    private fun showQueueUi(body: LinearLayout, working: Boolean): List<GalleryItem> {
        val byId = items.associateBy { it.key }
        val selected = review.queuedIds()
        val available = selected.mapNotNull(byId::get)
        val hidden = selected.size - available.size
        if (selected.isNotEmpty()) {
            body.addView(subtitle("Файлов: ${selected.size} · коснитесь карточки для просмотра"))
            body.gap(10)
        }
        if (hidden > 0) {
            body.addView(captionBox("Недоступны сейчас: $hidden. Они останутся в очереди."))
            body.gap(8)
        }
        if (selected.isEmpty()) {
            body.addView(col().apply {
                background = look.solid(look.surface, 27, look.stroke)
                look.inset(this, 20, 23)
                addView(look.tag("НЕТ ФАЙЛОВ"))
                gap(8)
                addView(look.text("Здесь пока пусто", 23f, heading = true))
                gap(9)
                addView(subtitle("Свайп влево или «На удаление» соберёт файлы здесь. Ничего не удалится без вашего подтверждения."))
            })
        } else {
            val last = (selected.lastIndex / 24).coerceAtLeast(0)
            queuePage = queuePage.coerceIn(0, last)
            selected.drop(queuePage * 24).take(24).forEachIndexed { i, id ->
                val item = byId[id]
                val number = queuePage * 24 + i + 1
                val shell = col().apply { background = look.solid(look.surface, 22, look.stroke); look.inset(this, 6, 5) }
                val ui = row().apply {
                    look.inset(this, 4, 4)
                    background = if (item == null) null else look.ripple(android.graphics.Color.TRANSPARENT, 18)
                    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                }
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; background = look.shaded(look.camera, look.cameraAlt, radius = 14)
                    clipToOutline = true
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val dimension = if (metrics.stackActions) dp(49) else dp(64)
                ui.addView(iv, LinearLayout.LayoutParams(dimension, dimension))
                ui.gap(10)
                val label = when { item == null -> "Недоступный файл"; item.isVideo -> "Видео"; item.screenshot -> "Скриншот"; else -> "Фото" }
                val caption = if (item == null) label else "$label, ${date(item)}"
                val meta = col().apply {
                    addView(look.text(label, 15f))
                    if (item != null) { gap(4); addView(subtitle(date(item), 12f)) }
                    importantForAccessibility = if (item == null) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
                ui.addWeighted(meta)
                if (item != null && !working) {
                    ui.contentDescription = "Открыть: $caption, номер $number"
                    ui.isFocusable = true
                    ui.setOnClickListener {
                        if (pendingIds == null && !preparing) QueueMediaPreview.show(this@MainActivity, iv, item.uri, item.isVideo)
                    }
                }
                if (item != null) requestThumb(item, iv, dp(144), previewSignal)
                val remove = look.action("Убрать", !working, SwipeTone.BARE) {
                    if (review.removeFromQueue(id)) { save(); notice = "Убрано из очереди."; render() }
                }.apply { contentDescription = "Убрать из очереди, $caption, номер $number" }
                if (metrics.stackActions) { shell.addView(ui); shell.addView(remove) }
                else shell.addView(row().apply { addWeighted(ui); addView(remove, LinearLayout.LayoutParams(-2, -2)) })
                body.addView(shell)
                body.gap(6)
            }
            if (last > 0) body.addView(row().apply {
                addWeighted(look.action("Назад", queuePage > 0 && !working) { queuePage--; viewport?.scrollTo(0,0); render() })
                gap(6)
                addView(subtitle("${queuePage + 1} / ${last + 1}"))
                gap(6)
                addWeighted(look.action("Дальше", queuePage < last && !working) { queuePage++; viewport?.scrollTo(0,0); render() })
            })
        }
        return available
    }

    private fun prepareTrash(selection: List<GalleryItem>) {
        if (pendingIds != null || preparing || selection.isEmpty()) return
        preparing = true
        notice = null
        render()
        worker.execute {
            val signal = CancellationSignal()
            val verified = runCatching { selection.filter { source.verifyCurrent(it, signal) } }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                preparing = false
                val valid = verified.getOrDefault(emptyList())
                if (valid.size != selection.size || valid.any { review.decision(it.key) != ReviewDecision.QUEUE_DELETE }) {
                    notice = "Часть файлов недоступна или изменилась. Ничего не отправлено; очередь сохранена."
                    load(clear = true)
                    return@post
                }
                try {
                    val request = MediaStore.createTrashRequest(contentResolver, valid.map { it.uri }, true)
                    pendingIds = ArrayList(valid.map { it.key })
                    startIntentSenderForResult(request.intentSender, TRASH, null, 0, 0, 0)
                } catch (_: Exception) {
                    pendingIds = null
                    notice = "Android не смог открыть подтверждение. Очередь сохранена."
                }
                render()
            }
        }
    }
}
