package com.twig.app.ui

import android.content.Context
import com.twig.app.OpenFiles
import com.twig.app.Prefs
import com.twig.app.SortSpec
import com.twig.core.FsRegistry
import com.twig.core.XFile

/** Files that take part in folder media paging: still images and videos, never directories or audio. */
internal fun isMediaFile(file: XFile): Boolean =
    !file.isDir && (OpenFiles.isImage(file) || OpenFiles.isVideo(file))

internal fun sameMedia(a: XFile, b: XFile): Boolean =
    a.scheme == b.scheme && a.path == b.path

/**
 * Same-directory images and videos in the pane's order, used by viewers opened outside a pane
 * ([OpenDispatch], "Open as", or as a fallback when no precomputed list was passed). Hidden
 * entries follow the app setting, matching the rows the user actually sees.
 */
internal fun mediaSiblings(context: Context, file: XFile): List<XFile> {
    val fs = runCatching { FsRegistry.of(file) }.getOrNull() ?: return listOf(file)
    val parent = runCatching { fs.resolve(file.parentPath) }.getOrNull()
        ?: XFile(file.scheme, file.parentPath, isDir = true)
    val visible = runCatching { fs.list(parent) }.getOrNull()
        ?.filter { isMediaFile(it) && (Prefs.showHidden(context) || !it.name.startsWith(".")) }
        ?: return listOf(file)
    val sorted = SortSpec.load(context).sort(visible)
    return sorted.takeIf { list -> list.any { sameMedia(it, file) } } ?: listOf(file)
}
