package com.twig.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.twig.app.OpenFiles
import com.twig.core.XFile

/**
 * Small in-memory cache of drag/swipe previews shared by the image viewer and video player.
 * Images decode at a bounded preview size; videos reuse the thumbnail pipeline (frame + cache).
 */
internal object MediaPreviewCache {
    private const val MAX_EDGE = 1280
    private val cache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024) / 12).toInt().coerceIn(4 * 1024, 32 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val waiters = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    private val main = Handler(Looper.getMainLooper())

    private fun keyOf(file: XFile) = "${file.scheme}\u0000${file.path}\u0000${file.size}\u0000${file.lastModified}"

    fun peek(file: XFile): Bitmap? = cache.get(keyOf(file))

    /** Delivers a preview on the main thread; callbacks for the same file share one load. */
    fun load(context: Context, file: XFile, onReady: (Bitmap?) -> Unit = {}) {
        val key = keyOf(file)
        val ready = cache.get(key)
        if (ready != null) {
            onReady(ready)
            return
        }
        val app = context.applicationContext
        synchronized(waiters) {
            val cached = cache.get(key)
            if (cached != null) {
                main.post { onReady(cached) }
                return
            }
            val list = waiters.getOrPut(key) { mutableListOf() }
            list.add(onReady)
            if (list.size > 1) return
        }
        Thread {
            val bitmap = runCatching { generate(app, file) }.getOrNull()
            if (bitmap != null) cache.put(key, bitmap)
            main.post {
                val listeners = synchronized(waiters) { waiters.remove(key).orEmpty() }
                listeners.forEach { it(bitmap) }
            }
        }.apply { isDaemon = true; name = "twig-preview" }.start()
    }

    private fun generate(ctx: Context, file: XFile): Bitmap? {
        return when {
            OpenFiles.isImage(file) && (file.scheme == "file" || file.scheme == "saf") -> {
                val decoded = decodeImage(ctx, file) ?: return null
                scaleDown(decoded.bmp, MAX_EDGE)
            }
            OpenFiles.isImage(file) || OpenFiles.isVideo(file) -> Thumbs.preview(ctx, file)
            else -> null
        }
    }

    private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
        val edge = maxOf(src.width, src.height)
        if (edge <= maxEdge) return src
        val scale = maxEdge.toFloat() / edge
        val out = Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        if (out !== src) src.recycle()
        return out
    }
}
