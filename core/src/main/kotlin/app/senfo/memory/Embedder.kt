package app.senfo.memory

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Zero-cost on-device embedder: hashes words and character trigrams into a fixed vector.
 * Not as smart as a neural model, but free, instant, offline, and good at fuzzy matches
 * ("run log" ≈ "running"). Behind an interface so a real on-device model can replace it.
 */
interface Embedder {
    val dim: Int
    fun embed(text: String): FloatArray
}

class HashingEmbedder(override val dim: Int = 256) : Embedder {
    override fun embed(text: String): FloatArray {
        val v = FloatArray(dim)
        val words = tokens(text)
        for (w in words) {
            add(v, "w:$w", 1.0f)
            val stem = stem(w)
            if (stem != w) add(v, "w:$stem", 0.7f)
            val padded = "^$w$"
            for (i in 0..padded.length - 3) add(v, "t:" + padded.substring(i, i + 3), 0.35f)
        }
        for (i in 0 until words.size - 1) add(v, "b:${words[i]} ${words[i + 1]}", 0.5f)
        normalize(v)
        return v
    }

    private fun add(v: FloatArray, f: String, w: Float) {
        val h = f.hashCode()
        val idx = Math.floorMod(h, dim)
        v[idx] += if ((h ushr 31) == 0) w else -w
    }

    companion object {
        private val stop = setOf("the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "my", "me", "i", "is", "it", "with", "app", "this", "that", "be", "at", "by")
        fun tokens(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in stop }
        fun stem(w: String) = when {
            w.endsWith("ing") && w.length > 5 -> w.dropLast(3).let { if (it.length > 2 && it[it.length - 1] == it[it.length - 2]) it.dropLast(1) else it }
            w.endsWith("ies") && w.length > 4 -> w.dropLast(3) + "y"
            w.endsWith("es") && w.length > 4 -> w.dropLast(2)
            w.endsWith("s") && w.length > 3 && !w.endsWith("ss") -> w.dropLast(1)
            w.endsWith("ed") && w.length > 4 -> w.dropLast(2)
            else -> w
        }
        fun normalize(v: FloatArray) {
            var n = 0.0
            for (x in v) n += x * x
            val s = sqrt(n).toFloat()
            if (s > 0) for (i in v.indices) v[i] /= s
        }
        fun cosine(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in 0 until minOf(a.size, b.size)) s += a[i] * b[i]
            return s
        }
        fun toBytes(v: FloatArray): ByteArray = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putFloat(it) } }.array()
        fun fromBytes(b: ByteArray?): FloatArray? = b?.let { val bb = ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN); FloatArray(it.size / 4) { bb.float } }
    }
}
