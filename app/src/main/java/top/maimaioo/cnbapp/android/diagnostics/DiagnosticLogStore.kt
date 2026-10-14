package top.maimaioo.cnbapp.android.diagnostics

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 仅保存本应用脱敏事件；固定容量轮转，逐条写入，不依赖 logcat 缓冲区。 */
internal class DiagnosticLogStore(private val directory: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private fun file(index: Int) = directory.resolve("events-$index.jsonl")

    fun append(entry: DiagnosticEntry, durable: Boolean = false) = synchronized(lock) {
        check(directory.isDirectory || directory.mkdirs()) { "Diagnostic storage unavailable" }
        val bytes = (json.encodeToString(entry) + "\n").toByteArray(Charsets.UTF_8)
        if (file(0).length() + bytes.size > FILE_BYTES) {
            check(!file(FILE_COUNT - 1).exists() || file(FILE_COUNT - 1).delete())
            for (index in FILE_COUNT - 2 downTo 0) {
                if (file(index).exists()) check(file(index).renameTo(file(index + 1)))
            }
        }
        val needsNewLine = file(0).takeIf { it.length() > 0L }?.let { current ->
            RandomAccessFile(current, "r").use { stream ->
                stream.seek(stream.length() - 1)
                stream.read() != '\n'.code
            }
        } ?: false
        FileOutputStream(file(0), true).use { stream ->
            if (needsNewLine) stream.write('\n'.code)
            stream.write(bytes)
            if (durable) stream.fd.sync()
        }
    }

    fun recent(limit: Int): List<DiagnosticEntry> = synchronized(lock) {
        val entries = ArrayDeque<DiagnosticEntry>()
        forEachEntry { entry ->
            if (entries.size == limit) entries.removeFirst()
            entries.addLast(entry)
        }
        entries.toList()
    }

    fun export(output: OutputStream, filter: DiagnosticFilter?, header: String) = synchronized(lock) {
        output.write(header.toByteArray(Charsets.UTF_8))
        forEachEntry { entry ->
            if (filter == null || filter.matches(entry)) output.write((entry.asLine() + "\n").toByteArray(Charsets.UTF_8))
        }
    }

    fun clear() = synchronized(lock) {
        for (index in 0 until FILE_COUNT) check(!file(index).exists() || file(index).delete())
    }

    private fun forEachEntry(consume: (DiagnosticEntry) -> Unit) {
        val cutoff = System.currentTimeMillis() - RETENTION_MILLIS
        for (index in FILE_COUNT - 1 downTo 0) {
            val source = file(index)
            if (!source.isFile) continue
            if (source.lastModified() < cutoff) {
                check(source.delete())
                continue
            }
            source.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    // 中断写入的末行不能阻止读取其他完整事件。
                    if (line.length <= MAX_LINE_CHARS) runCatching { json.decodeFromString<DiagnosticEntry>(line) }
                        .getOrNull()?.takeIf { it.timestampMillis >= cutoff }?.let(consume)
                }
            }
        }
    }

    companion object {
        const val FILE_COUNT = 5
        const val FILE_BYTES = 2L * 1024 * 1024
        const val RETENTION_MILLIS = 7L * 24 * 60 * 60 * 1000
        private const val MAX_LINE_CHARS = 128 * 1024
    }
}
