package app.senfo.android

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteProgram
import app.senfo.memory.SqlDb

/** [SqlDb] on Android's built-in SQLite. Arguments are bound with their real types. */
class AndroidSqlDb(context: Context, name: String = "senfo.db") : SqlDb {
    private val helper = object : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {} // Schema.create runs from Memory
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    }
    private val db: SQLiteDatabase get() = helper.writableDatabase

    override val hasFts: Boolean by lazy {
        runCatching { db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS __fts_probe USING fts4(x)"); db.execSQL("DROP TABLE IF EXISTS __fts_probe") }.isSuccess
    }

    override fun exec(sql: String, vararg args: Any?) {
        db.compileStatement(sql).use { st -> bind(st, args); st.execute() }
    }

    override fun query(sql: String, vararg args: Any?): List<Map<String, Any?>> {
        val factory = SQLiteDatabase.CursorFactory { _, driver, editTable, q -> bind(q, args); SQLiteCursor(driver, editTable, q) }
        return db.rawQueryWithFactory(factory, sql, null, null).use { c ->
            val out = ArrayList<Map<String, Any?>>(c.count)
            while (c.moveToNext()) {
                val row = LinkedHashMap<String, Any?>()
                for (i in 0 until c.columnCount) {
                    row[c.getColumnName(i)] = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
                        else -> c.getString(i)
                    }
                }
                out += row
            }
            out
        }
    }

    override fun <T> tx(block: () -> T): T {
        val d = db
        d.beginTransaction()
        try {
            val r = block()
            d.setTransactionSuccessful()
            return r
        } finally {
            d.endTransaction()
        }
    }

    private fun bind(p: SQLiteProgram, args: Array<out Any?>) {
        args.forEachIndexed { i, a ->
            val idx = i + 1
            when (a) {
                null -> p.bindNull(idx)
                is Int -> p.bindLong(idx, a.toLong())
                is Long -> p.bindLong(idx, a)
                is Double -> p.bindDouble(idx, a)
                is Float -> p.bindDouble(idx, a.toDouble())
                is Boolean -> p.bindLong(idx, if (a) 1 else 0)
                is ByteArray -> p.bindBlob(idx, a)
                else -> p.bindString(idx, a.toString())
            }
        }
    }
}
