package app.senfo.memory

/**
 * The tiny SQL surface memory needs. Android wraps SQLiteDatabase, tests and desktop wrap JDBC.
 * Values are Long, Double, String, ByteArray or null.
 */
interface SqlDb {
    fun exec(sql: String, vararg args: Any?)
    fun query(sql: String, vararg args: Any?): List<Map<String, Any?>>
    fun <T> tx(block: () -> T): T
    /** Whether full-text search (FTS4) works on this SQLite build. */
    val hasFts: Boolean get() = true
}

internal fun Map<String, Any?>.s(k: String) = this[k]?.toString()
internal fun Map<String, Any?>.l(k: String) = (this[k] as? Number)?.toLong() ?: this[k]?.toString()?.toLongOrNull() ?: 0L
internal fun Map<String, Any?>.d(k: String) = (this[k] as? Number)?.toDouble() ?: this[k]?.toString()?.toDoubleOrNull() ?: 0.0

object Schema {
    const val VERSION = 1
    val tables = listOf(
        // Episodic: everything the user did, zero tokens to record.
        "CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, kind TEXT NOT NULL, app_id TEXT, data TEXT)",
        "CREATE INDEX IF NOT EXISTS events_at ON events(at)",
        // App graph: apps, their typed ports, and links between apps.
        "CREATE TABLE IF NOT EXISTS apps(id TEXT PRIMARY KEY, title TEXT NOT NULL, icon TEXT, color TEXT, kind TEXT, source TEXT NOT NULL, signature TEXT, request TEXT, state TEXT, created INTEGER, used INTEGER, uses INTEGER DEFAULT 0, kept INTEGER DEFAULT 0, pinned INTEGER DEFAULT 0, emb BLOB)",
        "CREATE TABLE IF NOT EXISTS ports(app_id TEXT NOT NULL, name TEXT NOT NULL, dir TEXT NOT NULL, type TEXT, store TEXT, PRIMARY KEY(app_id, name))",
        "CREATE TABLE IF NOT EXISTS app_edges(src TEXT NOT NULL, dst TEXT NOT NULL, kind TEXT NOT NULL, port TEXT, created INTEGER, PRIMARY KEY(src, dst, kind, port))",
        // App data tables (the `store("name")` datasets), one row per record.
        "CREATE TABLE IF NOT EXISTS rows(id INTEGER PRIMARY KEY AUTOINCREMENT, ds TEXT NOT NULL, rid TEXT NOT NULL, data TEXT NOT NULL, at INTEGER)",
        "CREATE INDEX IF NOT EXISTS rows_ds ON rows(ds)",
        // Semantic: knowledge graph with bi-temporal edges (valid time and invalidation time).
        "CREATE TABLE IF NOT EXISTS nodes(id TEXT PRIMARY KEY, kind TEXT, name TEXT NOT NULL, at INTEGER, emb BLOB)",
        "CREATE TABLE IF NOT EXISTS edges(id INTEGER PRIMARY KEY AUTOINCREMENT, src TEXT NOT NULL, rel TEXT NOT NULL, dst TEXT NOT NULL, fact TEXT NOT NULL, t_valid INTEGER, t_invalid INTEGER, at INTEGER, source TEXT, trust TEXT DEFAULT 'user', emb BLOB)",
        "CREATE INDEX IF NOT EXISTS edges_src ON edges(src)",
        "CREATE INDEX IF NOT EXISTS edges_dst ON edges(dst)",
        // Procedural: skills (recipes that worked) and lessons (the self-improving overlay).
        "CREATE TABLE IF NOT EXISTS skills(id TEXT PRIMARY KEY, name TEXT, descr TEXT, body TEXT, wins INTEGER DEFAULT 0, losses INTEGER DEFAULT 0, at INTEGER)",
        "CREATE TABLE IF NOT EXISTS lessons(id TEXT PRIMARY KEY, text TEXT NOT NULL, scope TEXT, trace_ids TEXT NOT NULL, wins INTEGER DEFAULT 0, losses INTEGER DEFAULT 0, status TEXT NOT NULL, created INTEGER, last_used INTEGER, source TEXT)",
        "CREATE TABLE IF NOT EXISTS traces(id TEXT PRIMARY KEY, at INTEGER, intent TEXT, outcome TEXT, tokens INTEGER, json TEXT)",
        "CREATE TABLE IF NOT EXISTS kv(k TEXT PRIMARY KEY, v TEXT)",
    )
    // Full-text index over facts, apps and node names. FTS4 ships on every Android version we support.
    const val FTS = "CREATE VIRTUAL TABLE IF NOT EXISTS mem_fts USING fts4(ref, body)"

    fun create(db: SqlDb) = db.tx {
        tables.forEach { db.exec(it) }
        if (db.hasFts) db.exec(FTS)
        db.exec("INSERT OR REPLACE INTO kv(k, v) VALUES('schema', ?)", VERSION.toString())
    }
}
