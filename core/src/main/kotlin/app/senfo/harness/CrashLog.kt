package app.senfo.harness

import java.io.File

/**
 * A local crash diary: type, message and the top stack frames, never the user's prompts or app data.
 * Keeps the last [keep] entries in one small file next to the rescue file. Nothing is uploaded.
 */
class CrashLog(dir: File, private val keep: Int = 20, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, "senfo-crashes.txt")

    @Synchronized fun record(e: Throwable, where: String) {
        runCatching {
            val frames = e.stackTrace.take(8).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            val cause = generateSequence(e.cause) { it.cause }.take(3).joinToString(" / ") { it::class.simpleName ?: "?" }
            val line = "${clock()}\t$where\t${e::class.qualifiedName}\t${(e.message ?: "").take(160).replace('\t', ' ').replace('\n', ' ')}\t$frames\t$cause"
            val lines = (if (file.exists()) file.readLines() else emptyList()) + line
            file.writeText(lines.takeLast(keep).joinToString("\n") + "\n")
        }
    }

    fun entries(): List<String> = runCatching { if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList() }.getOrDefault(emptyList())
    fun clear() { file.delete() }
}
