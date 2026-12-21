package com.z2846852.mysoul

import android.util.AtomicFile
import java.io.File

/** Only the manifest is persisted, in the app's no-backup directory. Never uploaded. */
internal class TxtShelfCache(file: File) {
    private val storage = AtomicFile(file)
    private var generation = 0L
    private var memory: TxtShelf? = null

    @Synchronized fun session(): Session = Session(generation)

    @Synchronized fun clear() {
        generation++
        memory = null
        storage.delete()
    }

    inner class Session internal constructor(private val epoch: Long) {
        fun peek(): TxtShelf? = synchronized(this@TxtShelfCache) {
            if (epoch == generation) memory else null
        }

        fun read(): TxtShelf? = synchronized(this@TxtShelfCache) {
            if (epoch != generation) return@synchronized null
            memory?.let { return@synchronized it }
            runCatching {
                storage.openRead().use { input ->
                    val buffer = ByteArray(TxtLibrary.MAX_BYTES + 42)
                    var count = 0
                    while (count < buffer.size) {
                        val n = input.read(buffer, count, buffer.size - count)
                        if (n < 0) break
                        count += n
                    }
                    require(count <= TxtLibrary.MAX_BYTES + 41)
                    val bytes = buffer.copyOf(count)
                    val record = bytes.toString(Charsets.UTF_8)
                    TxtLibrary.parse(record.substringBefore('\n'), record.substringAfter('\n', ""))
                }
            }.getOrNull()?.also { memory = it }
        }

        fun write(shelf: TxtShelf, raw: String) = synchronized(this@TxtShelfCache) {
            if (epoch != generation) return@synchronized
            memory = shelf
            val bytes = (shelf.revision + "\n" + raw).toByteArray(Charsets.UTF_8)
            if (bytes.size > TxtLibrary.MAX_BYTES + 41) return@synchronized
            val output = runCatching { storage.startWrite() }.getOrNull() ?: return@synchronized
            try {
                output.write(bytes)
                storage.finishWrite(output)
            } catch (_: Exception) {
                storage.failWrite(output)
            }
        }
    }
}
