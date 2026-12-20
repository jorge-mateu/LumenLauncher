package com.lumen.launcher


import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.view.Gravity
import android.view.KeyEvent
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.DisplayMetrics
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserManager
import android.os.SystemClock
import android.util.Log
import android.provider.Settings
import android.graphics.Rect
import android.text.TextUtils
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.stream.Collectors

/** Tile artwork decoded ahead of drawing: a TV banner, or an icon when the app has none. */
/**
 * [tag] names where the art came from (a cache file, "glyph", "icon"); two loads that produce
 * the same tags drew the same thing, which is how a redraw is skipped.
 */
class TileArt(val banner: Bitmap?, val icon: Drawable?, val glyph: Bitmap? = null, val tag: String = "")

/**
 * Top-left corner for a [w]×[h] menu beside an anchor spanning [start]..[end] with its top at
 * [anchorTop]: to its right when that fits [margin] inside the screen, else to its left; the top
 * follows the anchor but stays on screen.
 */
internal fun placeBeside(start: Int, end: Int, anchorTop: Int, w: Int, h: Int, screenW: Int, screenH: Int, gap: Int, margin: Int): Pair<Int, Int> {
    val left = if (end + gap + w <= screenW - margin) end + gap else start - gap - w
    return left to anchorTop.coerceIn(margin, maxOf(margin, screenH - margin - h))
}

class MainActivity : Activity() {
    private lateinit var favorites: PackageSet
    private lateinit var hidden: PackageSet
    private var hiddenApps = emptyList<AppEntry>() // for the "show again" menu, sorted by label
    private lateinit var clock: TextView
    private lateinit var dock: LinearLayout
    private lateinit var rows: LinearLayout
    private var shownApps: Pair<List<String>, List<String>>? = null
    private lateinit var appOrder: AppOrder
    private var dockApps = mutableListOf<AppEntry>()
    private var gridApps = mutableListOf<AppEntry>()
    private var tileArt: Map<String, TileArt> = emptyMap()
    private val tiles = HashMap<String, View>()
    private val spot = Rect()
    private var moving: String? = null // key of the tile being moved, if any
    private var focusAfterRender: String? = null

    private val io = Executors.newFixedThreadPool(4)
    private var resumedAt = 0L
    private var firstPaintLogged = false

    /** Boot timeline marks: milliseconds since the TV was switched on, read by scripts/boot-bench.sh. */
    private fun mark(name: String, at: Long = SystemClock.elapsedRealtime()) = Log.i(TAG, "BOOT $name=$at")
    private var snapshotTried = false
    // Coming back to the home screen should cost nothing when nothing changed: the app list is
    // reloaded only when the system reports a package change (or every APPS_MAX_AGE_MS, for TV
    // input names).
    private var appsSeq = -1 // package-change sequence of the last full app load; -1 = none yet
    private var appsLoadedAt = 0L
    private var contrastApplied: Boolean? = null
    private var shownGlyph = 0
    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            clock.text = clockFormat.format(Date())
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened by name or from the TV's app drawer with the process dead, this is a standard-type
        // copy, and the next Home press made the real home one next to it (2 activities, Android 11).
        // The copy is closed when that happens.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            openedByName?.get()?.finish()
            openedByName = null
        } else {
            openedByName = java.lang.ref.WeakReference(this)
        }
        mark("proc_start", Process.getStartElapsedRealtime())
        mark("create")
        setContentView(R.layout.activity_main)
        // Pastel wallpaper: needs more colour stops than an XML gradient allows.
        findViewById<View>(R.id.root).background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                0xFFA2D6F5.toInt(), 0xFFB5DAF1.toInt(), 0xFFD1D6D8.toInt(),
                0xFFF2BB9A.toInt(), 0xFFF6ACA5.toInt(), 0xFFEBA8E7.toInt(),
            ),
        )
        if (unlocked) migrateToDeviceStorage() else registerUnlockReceiver()
        io.execute { BackToHomeService.restoreAfterForceStop(this) } // the launcher restarts right after a force-stop
        // Before unlock the system binds no service yet: only check on an ordinary start.
        if (unlocked) handler.postDelayed({
            if (!isDestroyed) Thread { BackToHomeService.restoreAfterForceStop(applicationContext, rebind = true) }.start()
        }, 3000)
        favorites = PackageSet(store, "favorites")
        hidden = PackageSet(store, "hidden")
        appOrder = AppOrder(store)
        clock = findViewById(R.id.clock)
        dock = findViewById(R.id.dock)
        rows = findViewById(R.id.rows)
        findViewById<View>(R.id.settings).apply {
            setOnClickListener {
                // Fire OS: ACTION_SETTINGS opens Amazon's home screen on its settings tab, under an ad
                // banner; this is the plain settings menu that Amazon's own Home long-press menu opens.
                val fireOs = if (!FIRE_TV) null else Intent(Intent.ACTION_MAIN).setClassName(
                    BackToHomeService.FIRE_TV_LAUNCHER, "${BackToHomeService.FIRE_TV_LAUNCHER}.ui.MainSettingsActivity")
                    .takeIf { packageManager.resolveActivity(it, 0) != null }
                open(fireOs ?: Intent(Settings.ACTION_SETTINGS))
            }
        }
        findViewById<View>(R.id.sources).apply {
            setOnClickListener { pickSource() }
        }
        // On Android TV this opens the network screen (cable and Wi-Fi), not only Wi-Fi.
        findViewById<View>(R.id.network).setOnClickListener { open(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        // The tiles' lift: on the light sky, the white fill alone barely tells the focused button apart (1.3:1).
        for (id in intArrayOf(R.id.network, R.id.sources, R.id.settings)) {
            findViewById<View>(id).onFocusChangeListener = scaleOnFocus(1.15f)
        }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback)
    }

    override fun onResume() {
        super.onResume()
        BackToHomeService.launcherShown = true
        BackToHomeService.amazonHomeWanted = false
        val t0 = SystemClock.elapsedRealtime()
        if (resumedAt == 0L) {
            mark("resume", t0)
            // When the system hears this activity is idle; after a restart that is what ends the boot animation.
            Looper.myQueue().addIdleHandler {
                mark("idle")
                idleSeen = true
                afterIdle?.let { handler.post(it) } // posted: the system is told of the idle before the tiles are built
                afterIdle = null
                false
            }
        }
        resumedAt = t0
        val appsChanged = appsSeq < 0 || packageManager.getChangedPackages(appsSeq) != null ||
            t0 - appsLoadedAt > APPS_MAX_AGE_MS
        if (appsChanged) refreshApps(t0) // picks up installs/uninstalls without a background receiver
        applyContrast()
        handler.post(tick)
    }

    override fun onPause() {
        BackToHomeService.launcherShown = false
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ---- Direct boot: what runs before the user is unlocked after a restart ----

    /** Storage readable before unlock. Holds nothing private: the app list, order and artwork. */
    private val store: Context by lazy { createDeviceProtectedStorageContext() }
    private val unlocked get() = getSystemService(UserManager::class.java).isUserUnlocked
    private var unlockReceiverRegistered = false
    private var idleSeen = false
    private var afterIdle: Runnable? = null // the saved tiles, held back until the first idle of a locked boot

    /** Before unlock only the saved snapshot is drawn; the live check waits for this. */
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshApps()
    }

    private fun registerUnlockReceiver() {
        registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        unlockReceiverRegistered = true
    }

    /** One-time move of state saved by earlier versions, which kept it in unlock-only storage. */
    private fun migrateToDeviceStorage() {
        for (name in listOf("favorites", "order")) store.moveSharedPreferencesFrom(this, name)
        listOf(
            File(filesDir, "snapshot.tsv") to File(store.filesDir, "snapshot.tsv"),
            File(cacheDir, "tiles") to File(store.cacheDir, "tiles"),
        ).forEach { (from, to) ->
            if (from.exists() && !to.exists()) {
                to.parentFile?.mkdirs()
                from.renameTo(to)
            }
        }
    }

    private var shownNetwork: Network? = null
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            shownNetwork = network
            showNetwork(caps)
        }

        override fun onLost(network: Network) {
            if (network == shownNetwork) showNetwork(null) // a replaced network is not "offline"
        }
    }

    private fun showNetwork(caps: NetworkCapabilities?) = runOnUiThread {
        val (glyph, label) = when {
            caps == null -> R.drawable.ic_offline to R.string.net_offline
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> R.drawable.ic_ethernet to R.string.net_cable
            // shortcut: other transports (Bluetooth/USB tethering, rare on a TV) show as Wi-Fi; add glyphs if one matters
            else -> R.drawable.ic_wifi to R.string.net_wifi
        }
        if (glyph == shownGlyph) return@runOnUiThread // Wi-Fi signal changes report the same glyph
        shownGlyph = glyph
        findViewById<ImageView>(R.id.network).apply {
            setImageResource(glyph)
            contentDescription = getString(label)
        }
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback)
        if (unlockReceiverRegistered) unregisterReceiver(unlockReceiver)
        io.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // This is the home screen: Back has nowhere to go.
    }

    /** Loads the app list and decodes every tile's artwork off the main thread, then draws. */
    private fun refreshApps(t0: Long = SystemClock.elapsedRealtime()) {
        val pinned = favorites.get()
        val order = appOrder.get()
        val hiddenKeys = hidden.get()
        val useSnapshot = !snapshotTried
        snapshotTried = true
        io.execute {
            // Fast path: draw what was on screen last time, straight from disk, before asking the
            // system anything. The full load below then corrects it only if something changed.
            val snapStart = SystemClock.elapsedRealtime()
            if (useSnapshot) readSnapshot().also { Log.i(TAG, "BENCH snapshot_ms=${SystemClock.elapsedRealtime() - snapStart}") }?.let { (apps, art) ->
                val (favs, rest) = splitApps(apps, pinned, order, hiddenKeys)
                val withInputs = hasInputs(apps, hiddenKeys)
                val posted = SystemClock.elapsedRealtime()
                val render = Runnable {
                    if (!isDestroyed) {
                        val start = SystemClock.elapsedRealtime()
                        showSources(withInputs)
                        renderApps(favs, rest, art)
                        Log.i(TAG, "BENCH ui_wait_ms=${start - posted} render_ms=${SystemClock.elapsedRealtime() - start}")
                    }
                }
                // After a restart the boot animation still covers the screen for 4 s or more once this
                // activity is idle: go idle first, draw the tiles right after.
                runOnUiThread { if (!unlocked && !idleSeen) afterIdle = render else render.run() }
            }
            // Before unlock the system lists only part of the apps and inputs: checking now would
            // replace a good snapshot with a nearly empty grid. The unlock receiver runs it later.
            if (!unlocked) return@execute
            // TV inputs come from a different system service: query them alongside the apps.
            val seq = packageManager.getChangedPackages(0)?.sequenceNumber ?: 0 // before listing: no change is missed
            // Common pool, not io: this join must not wait behind other io work.
            val inputs = CompletableFuture.supplyAsync { loadInputs(this) }
            val all = loadApps(this) + inputs.join()
            val (favs, rest) = splitApps(all, pinned, order, hiddenKeys)
            val hiddenNow = all.filter { it.packageName in hiddenKeys }.sortedBy { it.label.lowercase() }
            val listed = SystemClock.elapsedRealtime()
            // Common fork-join pool: the calling thread joins in, so this cannot starve `io`.
            val art = (favs + rest).parallelStream()
                .map { it.packageName to loadArt(it) }
                .collect(Collectors.toList())
                .toMap()
            val decoded = SystemClock.elapsedRealtime()
            writeSnapshot(favs + rest, art)
            runOnUiThread {
                val drawStart = SystemClock.elapsedRealtime()
                hiddenApps = hiddenNow
                appsSeq = seq
                appsLoadedAt = SystemClock.elapsedRealtime()
                showSources(hasInputs(all, hiddenKeys))
                if (!isDestroyed) renderApps(favs, rest, art)
                val now = SystemClock.elapsedRealtime()
                // Startup timings, read by scripts/bench.sh.
                Log.i(TAG, "BENCH apps_ms=${now - t0} list_ms=${listed - t0} art_ms=${decoded - listed} " +
                    "wait_ms=${drawStart - decoded} draw_ms=${now - drawStart} tiles=${tiles.size}")
            }
        }
    }

    private fun loadArt(app: AppEntry): TileArt {
        styleFor(app)?.let { return TileArt(null, null, crispGlyph(it.glyph), TAG_GLYPH) } // drawn by us
        // The finished tile bitmap is kept on disk, named after the app's last update, so an
        // unchanged app costs one small file read instead of decoding its full-size banner.
        val file = runCatching {
            val updated = packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val width = (tileWidth * TILE_FOCUS_SCALE).toInt()
            File(tileCache, "${app.packageName}-$updated-${width}x${width * 173 / 306}.raw")
        }.getOrNull()
        if (file != null) readTile(file)?.let { return TileArt(it, null, tag = file.name) }
        val banner = runCatching { hiResBanner(app.intent) }.getOrNull()
            ?: runCatching { packageManager.getActivityBanner(app.intent) }.getOrNull()
        if (banner != null) {
            val bitmap = rasterize(banner)
            val saved = file != null && runCatching {
                tileCache.mkdirs()
                tileCache.listFiles { f -> f.name.startsWith(app.packageName + "-") }?.forEach { it.delete() }
                file.writeBytes(ByteBuffer.allocate(bitmap.byteCount).also(bitmap::copyPixelsToBuffer).array())
            }.isSuccess
            return TileArt(bitmap, null, tag = if (saved) file!!.name else TAG_UNCACHED)
        }
        return TileArt(null, appIcon(app), tag = TAG_ICON)
    }

    /**
     * Tiles are cached as raw pixels, sized by the file name: reading them back is a plain
     * copy, with none of the decoding a PNG needs. Null if the file is missing or truncated.
     */
    private fun readTile(file: File): Bitmap? = runCatching {
        val (width, height) = file.name.substringAfterLast('-').removeSuffix(".raw").split('x').map(String::toInt)
        val bytes = file.readBytes()
        check(bytes.size == width * height * 4)
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(ByteBuffer.wrap(bytes)) }
    }.getOrNull()

    private fun appIcon(app: AppEntry): Drawable = runCatching { packageManager.getActivityIcon(app.intent) }
        .getOrDefault(packageManager.defaultActivityIcon)

    private val tileCache by lazy { File(store.cacheDir, "tiles") }
    private val snapshotFile by lazy { File(store.filesDir, "snapshot.tsv") }

    /** One line per tile: key, label, launch intent, kind and art tag. */
    private fun writeSnapshot(apps: List<AppEntry>, art: Map<String, TileArt>) = runCatching {
        val text = apps.joinToString("\n") { app ->
            val kind = when {
                !app.isInput -> "app"
                app.iconRes == R.drawable.ic_input -> "hdmi"
                else -> "av"
            }
            listOf(
                app.packageName,
                app.label.replace('\t', ' ').replace('\n', ' '),
                app.intent.toUri(Intent.URI_INTENT_SCHEME),
                kind,
                art[app.packageName]?.tag.orEmpty(),
            ).joinToString("\t")
        }
        if (!snapshotFile.exists() || snapshotFile.readText() != text) snapshotFile.writeText(text)
    }

    /** Null when there is no usable snapshot (first run, cleared cache, unreadable line). */
    private fun readSnapshot(): Pair<List<AppEntry>, Map<String, TileArt>>? = runCatching {
        val rows = snapshotFile.readLines().map { it.split('\t') }
        val apps = rows.map { (key, label, uri, kind) ->
            val icon = when (kind) {
                "hdmi" -> R.drawable.ic_input
                "av" -> R.drawable.ic_input_av
                else -> 0
            }
            AppEntry(label, key, Intent.parseUri(uri, Intent.URI_INTENT_SCHEME), icon)
        }
        val art = apps.indices.toList().parallelStream().map { i ->
            val app = apps[i]
            val tag = rows[i][4]
            val style = styleFor(app)
            app.packageName to when {
                style != null -> TileArt(null, null, crispGlyph(style.glyph), TAG_GLYPH)
                tag == TAG_ICON -> TileArt(null, appIcon(app), tag = TAG_ICON)
                // A missing cache file shows the icon until the full load brings the banner back.
                else -> readTile(File(tileCache, tag))?.let { TileArt(it, null, tag = tag) }
                    ?: TileArt(null, appIcon(app), tag = TAG_ICON)
            }
        }.collect(Collectors.toList()).toMap()
        apps to art
    }.getOrNull()

    /** The app's banner at the highest density it ships, not just the screen's own density. */
    private fun hiResBanner(intent: Intent): Drawable? {
        val info = packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
        val id = info.bannerResource
        if (id == 0) return null
        return packageManager.getResourcesForApplication(info.applicationInfo)
            .getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null)
    }

    /** Centre-crops the banner to the size of a focused (enlarged) tile so scaling never blurs it. */
    private fun rasterize(banner: Drawable): Bitmap {
        val width = (tileWidth * TILE_FOCUS_SCALE).toInt()
        val height = width * 173 / 306
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val sourceWidth = banner.intrinsicWidth.takeIf { it > 0 } ?: width
        val sourceHeight = banner.intrinsicHeight.takeIf { it > 0 } ?: height
        val scale = maxOf(width / sourceWidth.toFloat(), height / sourceHeight.toFloat())
        val w = (sourceWidth * scale).toInt()
        val h = (sourceHeight * scale).toInt()
        banner.setBounds((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        banner.isFilterBitmap = true
        banner.draw(Canvas(bitmap))
        return bitmap
    }

    private val glyphs = ConcurrentHashMap<Int, Bitmap>() // filled from background threads

    /**
     * A vector glyph rasterised at twice its on-screen size. Drawn straight from the vector it
     * is cached at rest size and goes soft when the focused tile is scaled up.
     */
    private fun crispGlyph(resId: Int): Bitmap = glyphs.getOrPut(resId) {
        val size = dp(40) * 2
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
            getDrawable(resId)!!.mutate().apply {
                setBounds(0, 0, size, size)
                draw(Canvas(bitmap))
            }
        }
    }

    /** Instructions for move mode, shown on screen for as long as the mode lasts. */
    private val moveHint by lazy {
        TextView(this).apply {
            setText(R.string.move_hint)
            setTextColor(getColor(R.color.label))
            textSize = 16f
            setBackgroundResource(R.drawable.sheet_bg_solid)
            setPadding(dp(22), dp(12), dp(22), dp(12))
            visibility = View.GONE
            val params = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            params.bottomMargin = dp(32)
            addContentView(this, params)
        }
    }

    /** Android's "high contrast text" setting: swap translucent glass for opaque, outlined surfaces. */
    private val highContrast
        get() = Settings.Secure.getInt(contentResolver, "high_text_contrast_enabled", 0) == 1

    private fun applyContrast() {
        val solid = highContrast
        if (solid == contrastApplied) return // new drawables and a layout pass on every Home otherwise
        contrastApplied = solid
        dock.setBackgroundResource(if (solid) R.drawable.dock_bg_solid else R.drawable.dock_bg)
        // setBackgroundResource drops padding the XML set, so restore it.
        dock.setPadding(dp(GAP), dp(GAP), dp(GAP), dp(GAP))
        for (id in intArrayOf(R.id.network, R.id.sources, R.id.settings)) {
            findViewById<View>(id).apply {
                setBackgroundResource(if (solid) R.drawable.icon_focus_solid else R.drawable.icon_focus)
                setPadding(dp(11), dp(11), dp(11), dp(11))
            }
        }
    }

    private val tileWidth by lazy {
        (resources.displayMetrics.widthPixels - 2 * dp(54) - (COLUMNS - 1) * dp(GAP)) / COLUMNS
    }

    private fun showSources(show: Boolean) {
        findViewById<View>(R.id.sources).visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun renderApps(favs: List<AppEntry>, rest: List<AppEntry>, art: Map<String, TileArt>) {
        // Name, label and art source: a snapshot and the full load that match produce equal keys.
        fun signature(app: AppEntry) = "${app.packageName}|${app.label}|${art[app.packageName]?.tag}"
        val key = favs.map(::signature) to rest.map(::signature)
        if (key == shownApps) return // keep focus where the user left it
        shownApps = key
        dockApps = favs.toMutableList()
        gridApps = rest.toMutableList()
        tileArt = art
        tiles.clear()

        dock.visibility = if (favs.isEmpty()) View.GONE else View.VISIBLE
        fill(dock, favs, art, tileWidth, inDock = true)
        fill(rows, rest, art, tileWidth, inDock = false)
        // FromTouch: also works if the last input was a touch, when plain requestFocus is refused.
        (tiles[focusAfterRender] ?: dock.firstTile() ?: rows.firstTile())?.requestFocusFromTouch()
        focusAfterRender = null
        if (!firstPaintLogged) {
            firstPaintLogged = true
            Log.i(TAG, "BENCH first_ms=${SystemClock.elapsedRealtime() - resumedAt}")
            mark("tiles_shown")
            // Runs right after the next frame's traversal: when the tiles were actually drawn.
            android.view.Choreographer.getInstance().postFrameCallback {
                handler.postAtFrontOfQueue { mark("tiles_drawn") }
            }
        }
    }

    private fun fill(
        container: LinearLayout,
        apps: List<AppEntry>,
        art: Map<String, TileArt>,
        tileWidth: Int,
        inDock: Boolean,
    ) {
        container.removeAllViews()
        val chunks = apps.chunked(COLUMNS)
        chunks.forEachIndexed { rowIndex, chunk ->
            val row = LinearLayout(this).apply { clipChildren = false }
            chunk.forEachIndexed { i, app ->
                val params = LinearLayout.LayoutParams(tileWidth, WRAP_CONTENT)
                if (i < chunk.lastIndex) params.marginEnd = dp(GAP)
                row.addView(cell(app, art[app.packageName], tileWidth, inDock), params)
            }
            val params = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            if (rowIndex < chunks.lastIndex) params.bottomMargin = dp(if (inDock) GAP else 18)
            container.addView(row, params)
        }
    }

    /** A tile plus, in the grid, the name that appears under it while focused. */
    private fun cell(app: AppEntry, art: TileArt?, tileWidth: Int, inDock: Boolean): View {
        val label = TextView(this).apply {
            text = app.label
            setTextAppearance(R.style.TileLabel)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END // long names end in "…" instead of being cut mid-letter
            alpha = 0f
        }
        val tile = FrameLayout(this).apply {
            isFocusable = true
            contentDescription = app.label
            setBackgroundResource(R.drawable.tile_bg)
            elevation = 0f // shadow only on the focused tile (translationZ): resting shadows on every tile halved the smooth frames at 1080p
            setOnClickListener { open(app.intent) }
            // Selection contour, or the ring that marks the tile being moved.
            foreground = getDrawable(if (app.packageName == moving) R.drawable.move_ring else R.drawable.tile_focus)
            setOnLongClickListener {
                tileMenu(app, inDock)
                true
            }
            val scale = scaleOnFocus(TILE_FOCUS_SCALE)
            setOnFocusChangeListener { v, focused ->
                scale.onFocusChange(v, focused)
                label.animate().alpha(if (focused) 1f else 0f).setDuration(150).setInterpolator(easeOut).start()
            }
        }
        val banner = art?.banner
        val style = styleFor(app)
        if (style != null) {
            tile.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(style.top, style.bottom),
            ).apply { cornerRadius = dp(18).toFloat() }
            layoutInflater.inflate(R.layout.tile_styled, tile)
            tile.findViewById<ImageView>(R.id.icon).setImageBitmap(art?.glyph ?: crispGlyph(style.glyph))
            tile.findViewById<TextView>(R.id.label).text = app.label
            label.text = "" // the name is already inside the tile; don't repeat it underneath
        } else if (banner != null) {
            tile.background = RoundedBitmapDrawable(banner, dp(18).toFloat())
        } else {
            // No TV banner: build the tile as an icon on a plain background layer.
            layoutInflater.inflate(R.layout.tile_fallback, tile)
            val icon = tile.findViewById<ImageView>(R.id.icon)
            val name = tile.findViewById<TextView>(R.id.label)
            tile.setBackgroundResource(R.drawable.tile_fallback_bg)
            icon.setImageDrawable(art?.icon)
            icon.layoutParams = icon.layoutParams.apply {
                width = dp(56)
                height = dp(56)
            }
            // No text inside the icon where the name shows under the tile; the dock has no such label.
            if (inDock) name.text = app.label else name.visibility = View.GONE
        }
        tiles[app.packageName] = tile
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(tile, tileWidth, tileWidth * 173 / 306)
            if (!inDock) addView(label, MATCH_PARENT, dp(32)) // a dock label would unbalance the dock
        }
    }

    private fun pickSource() {
        val inputs = loadInputs(this).sortedBy { it.label.lowercase() }
        if (inputs.isEmpty()) {
            Toast.makeText(this, R.string.no_sources, Toast.LENGTH_SHORT).show()
            return
        }
        // Anchored under the header buttons.
        showMenu(
            getString(R.string.sources),
            inputs.map { MenuRow(it.label, it.iconRes) { open(it.intent) } },
            Gravity.TOP or Gravity.END, x = dp(32), y = dp(76),
        )
    }

    private fun tileMenu(app: AppEntry, inDock: Boolean) {
        // Preinstalled apps and TV inputs cannot be removed, so they get no uninstall row.
        val removable = !app.isInput && runCatching {
            packageManager.getApplicationInfo(app.packageName, 0).flags and ApplicationInfo.FLAG_SYSTEM == 0
        }.getOrDefault(false)
        showMenu(
            app.label,
            listOfNotNull(
                MenuRow(getString(R.string.move)) {
                    moving = app.packageName
                    moveHint.visibility = View.VISIBLE
                    redrawApps(focus = app.packageName)
                },
                MenuRow(getString(if (inDock) R.string.unpin else R.string.pin)) {
                    favorites.toggle(app.packageName) // the tile changing place is the feedback
                    focusAfterRender = app.packageName
                    refreshApps()
                },
                MenuRow(getString(R.string.hide)) {
                    hidden.toggle(app.packageName)
                    // Drop the tile from what is on screen: no reload, focus stays in place.
                    val list = if (inDock) dockApps else gridApps
                    val i = list.indexOfFirst { it.packageName == app.packageName }
                    if (i >= 0) list.removeAt(i)
                    hiddenApps = (hiddenApps + app).sortedBy { it.label.lowercase() }
                    redrawApps(focus = list.getOrNull(i)?.packageName ?: list.getOrNull(i - 1)?.packageName ?: "")
                },
                if (hiddenApps.isNotEmpty()) MenuRow(getString(R.string.hidden_apps, hiddenApps.size)) { showHidden() } else null,
                // The system asks for confirmation; the tile disappears on return (onResume reloads).
                if (removable) MenuRow(getString(R.string.uninstall), destructive = true) {
                    open(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
                } else null,
            ),
            Gravity.CENTER,
            anchor = tiles[app.packageName],
        )
    }

    /** Picking a hidden app puts it back where it was (dock or grid). */
    private fun showHidden() = showMenu(
        getString(R.string.show_again),
        hiddenApps.map { app ->
            MenuRow(app.label, app.iconRes) {
                hidden.toggle(app.packageName)
                hiddenApps = hiddenApps - app
                focusAfterRender = app.packageName
                refreshApps()
            }
        },
        Gravity.CENTER,
    )

    private class MenuRow(
        val label: String,
        val iconRes: Int = 0,
        val destructive: Boolean = false,
        val action: () -> Unit,
    )

    /** Floating light panel with one focusable row per choice; with [anchor] it opens beside that view. */
    private fun showMenu(title: String, rows: List<MenuRow>, gravity: Int, x: Int = 0, y: Int = 0, anchor: View? = null) {
        val dialog = Dialog(this, R.style.SourcesDialog)
        val panel = layoutInflater.inflate(R.layout.dialog_sources, null) as LinearLayout
        if (highContrast) panel.setBackgroundResource(R.drawable.sheet_bg_solid).also { panel.setPadding(dp(10), dp(10), dp(10), dp(10)) }
        panel.findViewById<TextView>(R.id.menu_title).text = title
        for (item in rows) {
            val row = layoutInflater.inflate(R.layout.row_source, panel, false)
            val icon = row.findViewById<ImageView>(R.id.icon)
            if (item.iconRes != 0) icon.setImageResource(item.iconRes) else icon.visibility = View.GONE
            row.findViewById<TextView>(R.id.label).apply {
                text = item.label
                if (item.destructive) setTextColor(getColor(R.color.destructive))
            }
            row.setOnClickListener {
                dialog.dismiss()
                item.action()
            }
            row.onFocusChangeListener = scaleOnFocus(1.03f)
            panel.addView(row)
        }
        val width = dp(300)
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val height = panel.measuredHeight
        var winGravity = gravity
        var left = x
        var top = y
        // Grows out of where it was opened: the corner it hangs from, or the side facing the anchor.
        panel.pivotX = if (gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.END) width.toFloat() else width / 2f
        panel.pivotY = if (gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.TOP) 0f else height / 2f
        if (anchor != null) {
            val screen = resources.displayMetrics
            val at = IntArray(2).also { anchor.getLocationOnScreen(it) }
            val anchorEnd = at[0] + (anchor.width * anchor.scaleX).toInt()
            val spot = placeBeside(at[0], anchorEnd, at[1], width, height, screen.widthPixels, screen.heightPixels, gap = dp(20), margin = dp(32))
            left = spot.first
            top = spot.second
            val onRight = left > at[0]
            winGravity = Gravity.TOP or Gravity.START
            panel.pivotX = if (onRight) 0f else width.toFloat()
            panel.pivotY = (at[1] + anchor.height * anchor.scaleY / 2 - top).coerceIn(0f, height.toFloat())
        }
        // Room for the shadow: the window clips anything drawn past its edge.
        val shadowRoom = dp(24)
        panel.elevation = dp(16).toFloat()
        val frame = FrameLayout(this).apply {
            setPadding(shadowRoom, shadowRoom, shadowRoom, shadowRoom)
            clipToPadding = false
            addView(panel, MATCH_PARENT, WRAP_CONTENT)
        }
        // Offsets place the panel; edge-anchored windows start shadowRoom further out. Centred ones stay symmetric.
        if (winGravity != Gravity.CENTER) {
            left -= shadowRoom
            top -= shadowRoom
        }
        panel.alpha = 0f
        panel.scaleX = 0.94f
        panel.scaleY = 0.94f
        dialog.setOnShowListener {
            panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).setInterpolator(easeOut).start()
        }
        dialog.setContentView(frame)
        dialog.window?.apply {
            setGravity(winGravity)
            attributes = attributes.apply {
                this.x = left
                this.y = top
            }
            setLayout(width + 2 * shadowRoom, WRAP_CONTENT)
        }
        dialog.show()
    }

    /** Redraws the tiles from memory (no reload) and puts focus on [focus]. */
    private fun redrawApps(focus: String) {
        shownApps = null
        focusAfterRender = focus
        renderApps(dockApps, gridApps, tileArt)
    }

    // The remote's Menu button opens the focused tile's options, like holding OK does.
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        keyCode == KeyEvent.KEYCODE_MENU && currentFocus?.performLongClick() == true || super.onKeyUp(keyCode, event)

    /** While a tile is being moved the remote drives it: arrows move, OK or Back drops. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = moving ?: return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> moveTile(key, -1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveTile(key, 1)
            KeyEvent.KEYCODE_DPAD_UP -> moveTile(key, -COLUMNS)
            KeyEvent.KEYCODE_DPAD_DOWN -> moveTile(key, COLUMNS)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK ->
                if (event.repeatCount == 0) { // ignore the held OK that opened the menu
                    moving = null
                    moveHint.visibility = View.GONE
                    redrawApps(focus = key)
                }
        }
        return true
    }

    /** Shifts the tile within its own section (dock or grid) and saves the arrangement. */
    private fun moveTile(key: String, delta: Int) {
        val list = if (dockApps.any { it.packageName == key }) dockApps else gridApps
        val from = list.indexOfFirst { it.packageName == key }
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        appOrder.set((dockApps + gridApps).map { it.packageName })
        val before = tiles.mapValues { spotOf(it.value) }
        redrawApps(focus = key)
        slideFrom(before, held = key)
    }

    /** Where [v] is drawn, in scroll-content coordinates: layout position plus any slide in progress. */
    private fun spotOf(v: View): Pair<Float, Float> {
        spot.set(0, 0, 0, 0)
        findViewById<HomeScrollView>(R.id.root).offsetDescendantRectToMyCoords(v, spot)
        return spot.left + v.translationX to spot.top + v.translationY
    }

    /** The redrawn tiles glide from where they were to their new places, so a move reads as a move. */
    private fun slideFrom(before: Map<String, Pair<Float, Float>>, held: String) {
        val observer = findViewById<View>(R.id.root).viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                observer.removeOnPreDrawListener(this)
                for ((key, v) in tiles) {
                    val (x, y) = before[key] ?: continue
                    if (key == held) { // already lifted: don't replay the focus zoom on every step
                        v.animate().cancel()
                        v.scaleX = TILE_FOCUS_SCALE
                        v.scaleY = TILE_FOCUS_SCALE
                        v.translationZ = dp(8).toFloat()
                    }
                    val (nx, ny) = spotOf(v)
                    if (x == nx && y == ny) continue
                    v.translationX = x - nx
                    v.translationY = y - ny
                    v.animate().translationX(0f).translationY(0f).setDuration(200).setInterpolator(easeOut).start()
                }
                return true
            }
        })
    }

    private fun scaleOnFocus(factor: Float) = View.OnFocusChangeListener { v, focused ->
        val scale = if (focused) factor else 1f
        if (Build.VERSION.SDK_INT >= 28) {
            // The stock shadow is dense enough to read as the tile spilling out under its ring.
            v.outlineSpotShadowColor = 0x52000000
            v.outlineAmbientShadowColor = 0x29000000
        }
        v.animate().scaleX(scale).scaleY(scale)
            .translationZ(if (focused) dp(8).toFloat() else 0f)
            .setDuration(150).setInterpolator(easeOut).start()
    }

    // Ease-out: focus answers the remote at full speed and settles, instead of the default's slow start.
    private val easeOut = DecelerateInterpolator()

    private fun open(intent: Intent) {
        // Opening Amazon's home screen from here is deliberate: let it stay until the user is back.
        // Only that screen: its settings menu is in the same app, and Home from there must still come here.
        BackToHomeService.amazonHomeWanted = FIRE_TV &&
            BackToHomeService.isFireTvHome(packageManager.resolveActivity(intent, 0)?.activityInfo?.name)
        try {
            // No open animation: the app shows as soon as it draws, and the TV's GPU is not busy
            // animating two windows while the app starts.
            startActivity(intent, android.app.ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())
        } catch (e: Exception) { // app removed or not launchable any more
            BackToHomeService.amazonHomeWanted = false
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    private fun LinearLayout.firstTile(): View? {
        if (visibility != View.VISIBLE) return null
        val firstCell = (getChildAt(0) as? LinearLayout)?.getChildAt(0) as? LinearLayout
        return firstCell?.getChildAt(0)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        var openedByName: java.lang.ref.WeakReference<MainActivity>? = null // main thread only
        const val COLUMNS = 5
        const val GAP = 22
        const val TILE_FOCUS_SCALE = 1.15f
        const val TAG_GLYPH = "glyph"
        const val TAG_ICON = "icon"
        const val TAG_UNCACHED = "uncached"
        const val APPS_MAX_AGE_MS = 10 * 60_000L
        const val TAG = "Lumen"
    }
}
