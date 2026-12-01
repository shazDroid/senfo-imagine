package app.senfo.runtime

import app.senfo.sul.Values
import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.*
import java.util.concurrent.Executors

/**
 * QuickJS-backed [ScriptEngine]. Each call runs in a fresh context with a memory cap, a small
 * stack, an instrumented loop guard and a watchdog timeout. If the watchdog ever fires the
 * engine thread is abandoned and a new one is used, so the app never freezes.
 */
class QuickJsEngine(private val timeoutMs: Long = 800, private val memoryBytes: Long = 32L shl 20) : ScriptEngine {
    @Volatile private var executor = Executors.newSingleThreadExecutor { r -> Thread(r, "senfo-js").apply { isDaemon = true } }
    @Volatile private var dispatcher = executor.asCoroutineDispatcher()

    override suspend fun call(source: String, fn: String, args: List<Any?>, state: Map<String, Any?>): ScriptResult {
        if (!Regex("^[A-Za-z_$][\\w$]*$").matches(fn)) throw ScriptError("bad function name")
        val code = JsGuard.wrapCall(source, fn, Values.toJson(args).toString(), Values.toJson(state).toString(), deadlineMs = timeoutMs / 2)
        val d = dispatcher
        val json = try {
            withTimeout(timeoutMs) {
                withContext(d) {
                    val js = QuickJs.create(d)
                    try {
                        js.memoryLimit = memoryBytes
                        js.maxStackSize = 512L * 1024
                        js.evaluate<String>(code)
                    } finally { js.close() }
                }
            }
        } catch (e: TimeoutCancellationException) {
            resetThread()
            throw ScriptError("Logic took too long")
        } catch (e: Exception) {
            throw ScriptError(e.message?.lineSequence()?.firstOrNull() ?: "logic error")
        }
        val res = Values.parseJson(json) as? Map<*, *> ?: throw ScriptError("logic returned nothing")
        res["e"]?.let { throw ScriptError(Values.str(it)) }
        @Suppress("UNCHECKED_CAST")
        val later = (res["later"] as? Map<*, *>)?.let { l ->
            ScriptResult.Later(Values.num(l["ms"]).toLong(), l["s"] as? Map<String, Any?>, (l["fx"] as? List<*>)?.mapNotNull { it as? List<Any?> } ?: emptyList())
        }
        return ScriptResult(res["s"] as? Map<String, Any?>, (res["fx"] as? List<*>)?.mapNotNull { it as? List<Any?> } ?: emptyList(), res["r"], later)
    }

    private fun resetThread() {
        val old = executor
        executor = Executors.newSingleThreadExecutor { r -> Thread(r, "senfo-js").apply { isDaemon = true } }
        dispatcher = executor.asCoroutineDispatcher()
        old.shutdownNow()
    }

    override fun close() { executor.shutdownNow() }
}
