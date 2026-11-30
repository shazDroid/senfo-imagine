package app.senfo.memory

import java.sql.Connection
import java.sql.DriverManager

/** JDBC-backed [SqlDb] for desktop and tests (sqlite-jdbc). Android uses its own SQLiteDatabase wrapper. */
class JdbcSqlDb(private val conn: Connection) : SqlDb, AutoCloseable {
    private var depth = 0

    override fun exec(sql: String, vararg args: Any?) {
        synchronized(conn) { conn.prepareStatement(sql).use { st -> bind(st, args); st.execute() } }
    }

    override fun query(sql: String, vararg args: Any?): List<Map<String, Any?>> = synchronized(conn) {
        conn.prepareStatement(sql).use { st ->
            bind(st, args)
            st.executeQuery().use { rs ->
                val md = rs.metaData
                val out = ArrayList<Map<String, Any?>>()
                while (rs.next()) {
                    val row = LinkedHashMap<String, Any?>()
                    for (i in 1..md.columnCount) row[md.getColumnLabel(i)] = rs.getObject(i).let { if (it is Int) it.toLong() else it }
                    out += row
                }
                out
            }
        }
    }

    override fun <T> tx(block: () -> T): T = synchronized(conn) {
        if (depth > 0) { depth++; try { return block() } finally { depth-- } }
        depth++
        conn.autoCommit = false
        try {
            val r = block(); conn.commit(); r
        } catch (e: Throwable) {
            conn.rollback(); throw e
        } finally {
            conn.autoCommit = true; depth--
        }
    }

    private fun bind(st: java.sql.PreparedStatement, args: Array<out Any?>) {
        args.forEachIndexed { i, a ->
            when (a) {
                null -> st.setObject(i + 1, null)
                is Int -> st.setLong(i + 1, a.toLong())
                is Long -> st.setLong(i + 1, a)
                is Double -> st.setDouble(i + 1, a)
                is Boolean -> st.setLong(i + 1, if (a) 1 else 0)
                is ByteArray -> st.setBytes(i + 1, a)
                else -> st.setString(i + 1, a.toString())
            }
        }
    }

    override fun close() = conn.close()

    companion object {
        fun memory() = JdbcSqlDb(DriverManager.getConnection("jdbc:sqlite::memory:"))
        fun file(path: String) = JdbcSqlDb(DriverManager.getConnection("jdbc:sqlite:$path"))
    }
}
