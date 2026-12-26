package app.jasmine.nativeclient

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal object Subscriptions {
    data class Row(val id: Long, val title: String, val generation: String, val count: Int)
    private val database by lazy {
        object : SQLiteOpenHelper(PikaApplication.instance, "subscriptions.db", null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE owners(owner INTEGER PRIMARY KEY)")
                db.execSQL("""CREATE TABLE books(owner INTEGER, album INTEGER, title TEXT, generation TEXT,
                    baseline INTEGER, PRIMARY KEY(owner,album))""")
                db.execSQL("""CREATE TABLE chapters(owner INTEGER, album INTEGER, remote TEXT, known INTEGER,
                    seen INTEGER, unread INTEGER, PRIMARY KEY(owner,album,remote))""")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }.writableDatabase
    }
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val rows = mutableStateMapOf<Long, SnapshotStateMap<Long, Row>>()
    fun entries(owner: Long) = rows[owner]?.toMap().orEmpty()
    fun loaded(owner: Long) = owner in rows

    private fun migrate(db: SQLiteDatabase, owner: Long) {
        if (db.rawQuery("SELECT 1 FROM owners WHERE owner=?", arrayOf(owner.toString())).use { it.moveToFirst() }) return
        val data = PikaApplication.shelf(owner, "subscriptions")
        for (key in data.keys()) {
            val book = data.getJSONObject(key)
            fun ids(field: String): Set<String> {
                val array = book.optJSONArray(field) ?: return emptySet()
                return (0 until array.length()).map { array.getString(it) }.toSet()
            }
            val known = ids("known")
            val seen = ids("read")
            val unread = ids("unread")
            db.execSQL("INSERT INTO books VALUES(?,?,?,?,?)", arrayOf(owner, key.toLong(), book.optString("title"),
                book.optString("generation", UUID.randomUUID().toString()), if (book.has("known")) 1 else 0))
            for (id in known + seen + unread) {
                db.execSQL("INSERT INTO chapters VALUES(?,?,?,?,?,?)", arrayOf(owner, key.toLong(), id,
                    if (id in known) 1 else 0, if (id in seen) 1 else 0, if (id in unread && id !in seen) 1 else 0))
            }
        }
        db.execSQL("INSERT INTO owners VALUES(?)", arrayOf(owner))
    }

    private suspend fun update(owner: Long, ids: Set<Long>?, change: SQLiteDatabase.() -> Unit): Boolean = withContext(io) {
        val reload = if (loaded(owner)) ids else null
        if (ids == null && loaded(owner)) return@withContext true
        val current = mutableMapOf<Long, Row>()
        try {
            val db = database
            db.beginTransaction()
            try {
                if (reload == null) migrate(db, owner)
                db.change()
                if (reload == null) db.queryRows(owner, null, current)
                else reload.forEach { db.queryRows(owner, it, current) }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Subscriptions", "Subscription transaction failed", e)
            return@withContext false
        }
        Snapshot.withMutableSnapshot {
            val items = rows.getOrPut(owner) { mutableStateMapOf() }
            reload?.forEach { if (it !in current) items.remove(it) }
            items.putAll(current)
        }
        true
    }

    private fun SQLiteDatabase.queryRows(owner: Long, album: Long?, current: MutableMap<Long, Row>) {
        val filter = if (album == null) "" else " AND b.album=?"
        val args = listOfNotNull(owner, album).map { it.toString() }.toTypedArray()
        rawQuery("""SELECT b.album,b.title,b.generation,coalesce(sum(c.unread),0)
            FROM books b LEFT JOIN chapters c ON b.owner=c.owner AND b.album=c.album
            WHERE b.owner=?$filter GROUP BY b.album""", args).use {
            while (it.moveToNext()) current[it.getLong(0)] = Row(it.getLong(0), it.getString(1), it.getString(2), it.getInt(3))
        }
    }

    suspend fun load(owner: Long): Boolean = loaded(owner) || update(owner, null) {}

    suspend fun subscribe(owner: Long, album: Album) = update(owner, setOf(album.id)) {
        val token = UUID.randomUUID().toString()
        val valid = album.chapters.isNotEmpty() && album.chapters.all { it.remoteId.isNotBlank() }
        execSQL("INSERT OR IGNORE INTO books VALUES(?,?,?,?,?)", arrayOf(owner, album.id, album.title, token, if (valid) 1 else 0))
        if (generation(owner, album.id) != token) return@update
        for (chapter in album.chapters) if (chapter.remoteId.isNotBlank()) {
            execSQL("INSERT OR IGNORE INTO chapters VALUES(?,?,?,1,0,0)", arrayOf(owner, album.id, chapter.remoteId))
        }
    }

    suspend fun cancel(owner: Long, ids: Set<Long>) = update(owner, ids) {
        for (id in ids) {
            val args = arrayOf(owner.toString(), id.toString())
            delete("chapters", "owner=? AND album=?", args)
            delete("books", "owner=? AND album=?", args)
        }
    }

    suspend fun acknowledge(owner: Long, albumId: Long, remoteId: String, expected: String) {
        if (remoteId.isBlank() || (loaded(owner) && albumId !in entries(owner))) return
        update(owner, setOf(albumId)) {
            if (generation(owner, albumId) != expected) return@update
            execSQL("INSERT OR REPLACE INTO chapters VALUES(?,?,?,1,1,0)", arrayOf(owner, albumId, remoteId))
        }
    }

    private fun SQLiteDatabase.generation(owner: Long, id: Long) =
        rawQuery("SELECT generation FROM books WHERE owner=? AND album=?", arrayOf(owner.toString(), id.toString()))
            .use { if (it.moveToFirst()) it.getString(0) else null }

    private suspend fun merge(owner: Long, album: Album, expected: String) = update(owner, setOf(album.id)) {
        if (generation(owner, album.id) != expected) return@update
        val ids = album.chapters.map { it.remoteId }.toSet()
        require(ids.isNotEmpty() && ids.none { it.isBlank() } && ids.size == album.chapters.size)
        val args = arrayOf(owner.toString(), album.id.toString())
        val baseline = rawQuery("SELECT baseline FROM books WHERE owner=? AND album=?", args).use {
            it.moveToFirst() && it.getInt(0) == 1
        }
        val known = mutableSetOf<String>()
        rawQuery("SELECT remote FROM chapters WHERE owner=? AND album=? AND known=1", args).use {
            while (it.moveToNext()) known.add(it.getString(0))
        }
        for (remote in known - ids) {
            execSQL("UPDATE chapters SET known=0,unread=0 WHERE owner=? AND album=? AND remote=?", arrayOf(owner, album.id, remote))
        }
        for (remote in ids - known) {
            val key = arrayOf(owner, album.id, remote)
            execSQL("INSERT OR IGNORE INTO chapters VALUES(?,?,?,0,0,0)", key)
            execSQL("UPDATE chapters SET known=1,unread=CASE WHEN seen=1 THEN 0 ELSE ? END WHERE owner=? AND album=? AND remote=?",
                arrayOf(if (baseline) 1 else 0, owner, album.id, remote))
        }
        execSQL("UPDATE books SET title=?,baseline=1 WHERE owner=? AND album=?", arrayOf(album.title, owner, album.id))
    }

    private val running = mutableMapOf<Pair<Long, String>, Deferred<Int>>()
    private val lastCheck = mutableMapOf<Pair<Long, String>, Long>()
    private val slots = Semaphore(2)

    suspend fun check(owner: Long, gateway: ReaderGateway, manual: Boolean = true): Int? = withContext(Dispatchers.Main.immediate) {
        if (!load(owner)) return@withContext null
        val key = owner to gateway.routeKey
        running[key]?.let { active ->
            try {
                return@withContext active.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (running[key] === active) running.remove(key)
            }
        }
        val last = lastCheck[key]
        if (!manual && last != null && SystemClock.elapsedRealtime() - last < 30 * 60_000L) return@withContext 0
        val pending = entries(owner).values.iterator()
        if (!pending.hasNext()) return@withContext 0
        val job = async(start = CoroutineStart.LAZY) {
            List(2) {
                async {
                    var failures = 0
                    while (pending.hasNext()) {
                        val row = pending.next()
                        slots.withPermit {
                            if (entries(owner)[row.id]?.generation != row.generation) return@withPermit
                            try {
                                if (!merge(owner, gateway.album(row.id, refresh = true), row.generation)) failures++
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failures++
                            }
                        }
                    }
                    failures
                }
            }.awaitAll().sum()
        }
        running[key] = job
        try {
            job.await().also { if (it == 0) lastCheck[key] = SystemClock.elapsedRealtime() }
        } finally {
            if (running[key] === job) running.remove(key)
        }
    }
}
