package com.lumen.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import java.io.File
import java.nio.ByteBuffer
import java.util.stream.Collectors

/** One snapshot line: what a tile needs to be drawn again without asking the system. */
data class SnapshotRow(val key: String, val label: String, val uri: String, val kind: String, val tag: String) {
    fun toLine() = listOf(key, label.replace('\t', ' ').replace('\n', ' '), uri, kind, tag).joinToString("\t")

    companion object {
        /** Null for a line with fields missing: the reader then takes the whole snapshot as unusable. */
        fun parse(line: String): SnapshotRow? =
            line.split('\t').takeIf { it.size >= 5 }?.let { SnapshotRow(it[0], it[1], it[2], it[3], it[4]) }
    }
}

/**
 * What the home screen keeps on disk in [store] to draw itself without asking the system: each
 * tile's finished artwork, [artWidth] pixels wide (a focused tile), and the list of tiles last shown.
 */
class TileStore(private val context: Context, store: Context, private val artWidth: Int) {
    fun loadArt(app: AppEntry): TileArt {
        styleFor(app)?.let { return TileArt(null, null, context.crispGlyph(it.glyph), TAG_GLYPH) } // drawn by us
        // The finished tile bitmap is kept on disk, named after the app's last update, so an
        // unchanged app costs one small file read instead of decoding its full-size banner.
        val file = runCatching {
            val updated = context.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            File(tileCache, "${app.packageName}-$updated-${artWidth}x${artWidth * 173 / 306}.raw")
        }.getOrNull()
        if (file != null) readTile(file)?.let { return TileArt(it, null, tag = file.name) }
        val banner = runCatching { hiResBanner(app.intent) }.getOrNull()
            ?: runCatching { context.packageManager.getActivityBanner(app.intent) }.getOrNull()
        if (banner != null) {
            val bitmap = rasterize(banner)
            val saved = file?.takeIf {
                runCatching {
                    tileCache.mkdirs()
                    tileCache.listFiles { f -> f.name.startsWith(app.packageName + "-") }?.forEach(File::delete)
                    it.writeBytes(ByteBuffer.allocate(bitmap.byteCount).also(bitmap::copyPixelsToBuffer).array())
                }.isSuccess
            }
            return TileArt(bitmap, null, tag = saved?.name ?: TAG_UNCACHED)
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

    private fun appIcon(app: AppEntry): Drawable = runCatching { context.packageManager.getActivityIcon(app.intent) }
        .getOrDefault(context.packageManager.defaultActivityIcon)

    private val tileCache = File(store.cacheDir, "tiles")
    private val snapshotFile = File(store.filesDir, "snapshot.tsv")

    /** One line per tile: key, label, launch intent, kind and art tag. */
    fun writeSnapshot(apps: List<AppEntry>, art: Map<String, TileArt>) = runCatching {
        val text = apps.joinToString("\n") { app ->
            val kind = when {
                !app.isInput -> "app"
                app.iconRes == R.drawable.ic_input -> "hdmi"
                else -> "av"
            }
            SnapshotRow(app.packageName, app.label, app.intent.toUri(Intent.URI_INTENT_SCHEME), kind, art[app.packageName]?.tag.orEmpty()).toLine()
        }
        if (!snapshotFile.exists() || snapshotFile.readText() != text) snapshotFile.writeText(text)
    }

    /** Null when there is no usable snapshot (first run, cleared cache, unreadable line). */
    fun readSnapshot(): Pair<List<AppEntry>, Map<String, TileArt>>? = runCatching {
        val rows = snapshotFile.readLines().map { SnapshotRow.parse(it) ?: return null }
        val apps = rows.map { row ->
            val icon = when (row.kind) {
                "hdmi" -> R.drawable.ic_input
                "av" -> R.drawable.ic_input_av
                else -> 0
            }
            AppEntry(row.label, row.key, Intent.parseUri(row.uri, Intent.URI_INTENT_SCHEME), icon)
        }
        val art = apps.indices.toList().parallelStream().map { i ->
            val app = apps[i]
            val tag = rows[i].tag
            val style = styleFor(app)
            app.packageName to when {
                style != null -> TileArt(null, null, context.crispGlyph(style.glyph), TAG_GLYPH)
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
        val info = context.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
        val id = info.bannerResource
        if (id == 0) return null
        return context.packageManager.getResourcesForApplication(info.applicationInfo)
            .getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null)
    }

    /** Centre-crops the banner to the size of a focused (enlarged) tile so scaling never blurs it. */
    private fun rasterize(banner: Drawable): Bitmap {
        val width = artWidth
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

    private companion object {
        const val TAG_GLYPH = "glyph"
        const val TAG_ICON = "icon"
        const val TAG_UNCACHED = "uncached"
    }
}
