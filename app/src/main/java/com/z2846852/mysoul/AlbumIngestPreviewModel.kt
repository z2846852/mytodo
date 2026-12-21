package com.z2846852.mysoul

/** In-memory processing item, local to the backup screen. Never written to a notice, cache or report. */
internal class IngestPreviewItem(
    val uri: String, val name: String, source: String, val image: Boolean, val trial: Boolean
) {
    val folder = source.substringBeforeLast('/', "").ifBlank { "相册根目录" }
}

/** File names are only shown when the Activity has verified the appropriate media grant. */
internal data class AlbumProcessingText(val folder: String, val file: String) {
    companion object {
        fun from(item: IngestPreviewItem?, active: Boolean, authorized: Boolean): AlbumProcessingText? {
            if (!active) return null
            if (!authorized || item == null) return AlbumProcessingText("文件夹 · —", "正在处理待传队列")
            return AlbumProcessingText("文件夹 · " + item.folder, item.name)
        }
    }
}
