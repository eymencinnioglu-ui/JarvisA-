package com.jarvis.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Msg(val role: String, val text: String)

class Db(c: Context) : SQLiteOpenHelper(c, "jarvis.db", null, 1) {
    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT, content TEXT, ts INTEGER)")
        d.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT, ts INTEGER)")
    }
    override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) {}

    fun addMsg(role: String, text: String) {
        writableDatabase.insert("messages", null, ContentValues().apply {
            put("role", role); put("content", text); put("ts", System.currentTimeMillis())
        })
    }
    fun recent(n: Int): List<Msg> {
        val l = ArrayList<Msg>()
        readableDatabase.rawQuery("SELECT role,content FROM messages ORDER BY id DESC LIMIT ?", arrayOf(n.toString())).use {
            while (it.moveToNext()) l.add(Msg(it.getString(0), it.getString(1)))
        }
        return l.reversed()
    }
    fun search(q: String): List<Msg> {
        val l = ArrayList<Msg>()
        readableDatabase.rawQuery("SELECT role,content FROM messages WHERE content LIKE ? ORDER BY id DESC LIMIT 30", arrayOf("%$q%")).use {
            while (it.moveToNext()) l.add(Msg(it.getString(0), it.getString(1)))
        }
        return l
    }
    fun clearMessages() { writableDatabase.delete("messages", null, null) }
    fun addNote(t: String) {
        writableDatabase.insert("notes", null, ContentValues().apply { put("text", t); put("ts", System.currentTimeMillis()) })
    }
    fun notes(): List<Pair<Long, String>> {
        val l = ArrayList<Pair<Long, String>>()
        readableDatabase.rawQuery("SELECT id,text FROM notes ORDER BY id DESC", null).use {
            while (it.moveToNext()) l.add(it.getLong(0) to it.getString(1))
        }
        return l
    }
    fun delNote(id: Long) { writableDatabase.delete("notes", "id=?", arrayOf(id.toString())) }
}
