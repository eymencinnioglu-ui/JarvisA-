package com.jarvis.ai

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class UiMsg(val role: String, text: String) { var text by mutableStateOf(text) }

private const val SYSTEM = "Sen Jarvis'sin: cihazda yerel çalışan bir yazılım geliştirme ve teknik analiz asistanısın. " +
    "Kısa, doğru ve tutarlı cevap ver. Varsayımlarını belirt. Emin değilsen veya bilgi eksikse bunu söyle. " +
    "Kullanıcının dilinde cevap ver."

class ChatViewModel(private val a: Application) : AndroidViewModel(a) {
    private val db = Db(a)
    private val bridge = LlamaBridge()
    private val dir = File(a.filesDir, "models").apply { mkdirs() }
    private var handle = 0L

    val messages = mutableStateListOf<UiMsg>()
    val models = mutableStateListOf<File>()
    val notes = mutableStateListOf<Pair<Long, String>>()
    val searchResults = mutableStateListOf<Msg>()
    var status by mutableStateOf("Model yüklü değil")
    var busy by mutableStateOf(false)
    var loaded by mutableStateOf<String?>(null)
    var attachment by mutableStateOf<String?>(null)
    var attachName by mutableStateOf<String?>(null)
    var theme by mutableStateOf(Prefs.int(a, "theme", 0))
    // Conservative defaults for entry-level phones. Settings are clamped again before inference.
    var nCtx by mutableStateOf(Prefs.int(a, "ctx", 1024).coerceIn(512, 2048))
    var threads by mutableStateOf(Prefs.int(a, "threads", DeviceGuard.recommendedThreads()).coerceIn(1, 2))
    var maxTok by mutableStateOf(Prefs.int(a, "maxtok", 256).coerceIn(64, 512))

    init {
        db.recent(40).forEach { messages.add(UiMsg(it.role, it.text)) }
        refreshModels(); refreshNotes()
    }

    fun setTheme(v: Int) { theme = v; Prefs.setInt(a, "theme", v) }
    fun setCtx(v: Int) { nCtx = v.coerceIn(512, 2048); Prefs.setInt(a, "ctx", nCtx) }
    fun setThreads(v: Int) { threads = v.coerceIn(1, 2); Prefs.setInt(a, "threads", threads) }
    fun setMaxTok(v: Int) { maxTok = v.coerceIn(64, 512); Prefs.setInt(a, "maxtok", maxTok) }

    fun refreshModels() {
        models.clear()
        models.addAll(dir.listFiles { f -> f.name.endsWith(".gguf") }?.sortedBy { it.name } ?: emptyList())
    }

    // ---------- Model yönetimi ----------
    fun load(f: File) {
        if (busy) return
        if (!f.isFile || f.length() < 4 || f.length() > dir.usableSpace) {
            status = "Model dosyası geçersiz veya depolama alanı yetersiz."
            return
        }
        val magic = runCatching { f.inputStream().use { ByteArray(4).also { b -> if (it.read(b) != 4) throw IllegalStateException() } } }.getOrNull()
        if (magic == null || String(magic) != "GGUF") { status = "Dosya geçerli bir GGUF modeli değil."; return }
        val est = DeviceGuard.estimateMb(f.length(), nCtx)
        val avail = DeviceGuard.availMb(a)
        if (est > avail - 450) {
            status = "RAM yetersiz: tahmini $est MB gerekli, boş $avail MB. Model yüklenmedi."
            return
        }
        busy = true; status = "Yükleniyor: ${f.name}"
        viewModelScope.launch(Dispatchers.Default) {
            try {
                if (handle != 0L) { bridge.nativeFree(handle); handle = 0L; loaded = null }
                val h = bridge.nativeLoad(f.absolutePath)
                if (h == 0L) status = "Model yüklenemedi (dosya bozuk veya desteklenmiyor)."
                else { handle = h; loaded = f.name; status = "Hazır: ${f.name}" }
            } catch (t: Throwable) { status = "Yükleme hatası: ${t.message}" }
            finally { busy = false }
        }
    }

    fun unload() {
        if (busy) return
        if (handle != 0L) { bridge.nativeFree(handle); handle = 0L }
        loaded = null; status = "Model boşaltıldı"
    }

    fun delete(f: File) {
        if (loaded == f.name) unload()
        f.delete(); refreshModels()
    }

    private fun saveModel(name: String, input: InputStream, total: Long) {
        val tmp = File(dir, "$name.part")
        tmp.outputStream().use { o ->
            val buf = ByteArray(1 shl 16)
            var done = 0L; var last = 0L; var r: Int
            while (input.read(buf).also { r = it } > 0) {
                o.write(buf, 0, r); done += r
                if (done - last > 8_000_000) {
                    last = done
                    status = "İndiriliyor/kopyalanıyor: ${done / 1048576} MB" + if (total > 0) " / ${total / 1048576} MB" else ""
                }
            }
        }
        val ok = tmp.inputStream().use { s -> val h = ByteArray(4); s.read(h) == 4 && String(h) == "GGUF" }
        if (!ok) { tmp.delete(); status = "Geçerli bir GGUF dosyası değil."; return }
        val dest = File(dir, name)
        dest.delete(); tmp.renameTo(dest)
        status = "Model eklendi: $name"
    }

    private fun safeName(n: String) = n.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun nameOf(uri: Uri): String {
        a.contentResolver.query(uri, null, null, null, null)?.use {
            val i = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && it.moveToFirst()) return it.getString(i)
        }
        return uri.lastPathSegment ?: "dosya"
    }

    fun importModel(uri: Uri) {
        val name = safeName(nameOf(uri))
        if (!name.endsWith(".gguf", true)) { status = "Yalnızca .gguf dosyaları kabul edilir."; return }
        busy = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val size = a.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
                if (size > dir.usableSpace) { status = "Depolama alanı yetersiz."; return@launch }
                a.contentResolver.openInputStream(uri)!!.use { saveModel(name, it, size) }
            } catch (t: Throwable) { status = "İçe aktarma hatası: ${t.message}" }
            finally { busy = false; refreshModels() }
        }
    }

    fun download(url: String) {
        val name = safeName(url.substringAfterLast('/').substringBefore('?'))
        if (!url.startsWith("https://") || !name.endsWith(".gguf", true)) { status = "https:// ile başlayan bir .gguf bağlantısı girin."; return }
        busy = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 30000
                val total = c.contentLengthLong
                if (total > dir.usableSpace) { status = "Depolama alanı yetersiz."; return@launch }
                c.inputStream.use { saveModel(name, it, total) }
            } catch (t: Throwable) { status = "İndirme hatası: ${t.message}" }
            finally { busy = false; refreshModels() }
        }
    }

    // ---------- Dosya ekleme (salt okunur) ----------
    private val textExt = setOf("txt", "md", "json", "html", "css", "js", "ts", "py", "java", "kt", "c", "cpp", "h",
        "sql", "sh", "xml", "gradle", "kts", "yml", "yaml", "csv")

    fun attach(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val name = nameOf(uri)
                val cap = nCtx * 3 / 2
                val sb = StringBuilder()
                if (name.endsWith(".zip", true)) {
                    val names = StringBuilder("Dosyalar:\n")
                    val body = StringBuilder()
                    ZipInputStream(a.contentResolver.openInputStream(uri)!!).use { z ->
                        var e = z.nextEntry
                        var entries = 0
                        var totalRead = 0L
                        val maxEntries = 300
                        val maxZipBytes = 2L * 1024 * 1024
                        while (e != null && entries < maxEntries && body.length < cap && totalRead < maxZipBytes) {
                            entries++
                            if (!e.isDirectory) {
                                // Only display a safe, bounded file listing; never extract archive paths.
                                names.append(e.name.take(240)).append('\n')
                                val ext = e.name.substringAfterLast('.', "").lowercase()
                                if (ext in textExt) {
                                    val out = java.io.ByteArrayOutputStream()
                                    val buf = ByteArray(8192)
                                    var n: Int
                                    while (body.length + out.size() < cap && totalRead < maxZipBytes && z.read(buf).also { n = it } > 0) {
                                        val take = minOf(n, cap - body.length - out.size(), (maxZipBytes - totalRead).toInt())
                                        if (take <= 0) break
                                        out.write(buf, 0, take); totalRead += take
                                    }
                                    if (out.size() > 0) body.append("\n--- ${e.name.take(240)} ---\n").append(String(out.toByteArray(), Charsets.UTF_8))
                                } else {
                                    val discard = ByteArray(4096)
                                    while (totalRead < maxZipBytes && z.read(discard) > 0) totalRead += minOf(discard.size.toLong(), maxZipBytes - totalRead)
                                }
                            }
                            z.closeEntry()
                            e = z.nextEntry
                        }
                        if (e != null) names.append("\n[Arşiv güvenlik sınırı nedeniyle kısaltıldı.]\n")
                    }
                    sb.append(names).append(body)
                } else {
                    a.contentResolver.openInputStream(uri)!!.bufferedReader().use {
                        val buf = CharArray(cap); val n = it.read(buf).coerceAtLeast(0); sb.append(buf, 0, n)
                    }
                }
                attachment = sb.toString().take(cap); attachName = name
                status = "Ek hazır: $name (en fazla $cap karakter kullanılır)"
            } catch (t: Throwable) { status = "Dosya okunamadı: ${t.message}" }
        }
    }

    // ---------- Sohbet ----------
    fun stop() { if (busy) bridge.nativeStop() }

    fun send(text: String) {
        if (busy || text.isBlank()) return
        if (handle == 0L) { status = "Önce Modeller sekmesinden bir model yükleyin."; return }
        val att = attachment
        val user = if (att != null) "Dosya: $attachName\n```\n$att\n```\n\n$text" else text
        val shown = text + if (att != null) "\n[Ek: $attachName]" else ""
        attachment = null; attachName = null

        val safeCtx = nCtx.coerceIn(512, 2048)
        val safeMaxTok = maxTok.coerceIn(64, 512).coerceAtMost(safeCtx / 3)
        val safeThreads = threads.coerceIn(1, 2)
        val sys = SYSTEM + db.notes().take(8).joinToString("") { "\nNot: ${it.second.take(500)}" }
        var budget = ((safeCtx - safeMaxTok) * 2 - sys.length - user.length).coerceAtLeast(0)
        val hist = ArrayList<UiMsg>()
        for (m in messages.reversed()) {
            if (m.text.isBlank()) continue
            if (m.text.length > budget) break
            budget -= m.text.length; hist.add(0, m)
        }
        val roles = ArrayList<String>(); val contents = ArrayList<ByteArray>()
        roles.add("system"); contents.add(sys.toByteArray())
        hist.forEach { roles.add(it.role); contents.add(it.text.toByteArray()) }
        roles.add("user"); contents.add(user.toByteArray())

        messages.add(UiMsg("user", shown)); db.addMsg("user", text)
        val reply = UiMsg("assistant", ""); messages.add(reply)
        busy = true; status = "Yanıt oluşturuluyor..."

        viewModelScope.launch(Dispatchers.Default) {
            var note = ""
            try {
                val sb = StringBuilder(); var n = 0
                val cb = object : TokenCallback {
                    override fun onToken(bytes: ByteArray): Boolean {
                        sb.append(String(bytes, Charsets.UTF_8)); reply.text = sb.toString()
                        if (++n % 8 == 0) {
                            if (DeviceGuard.lowMemory(a)) { note = "Düşük bellek: üretim durduruldu."; return false }
                            if (DeviceGuard.hot(a)) { note = "Cihaz ısındı: üretim duraklatıldı."; return false }
                        }
                        return true
                    }
                }
                val err = bridge.nativeGenerate(handle, roles.toTypedArray(), contents.toTypedArray(), safeMaxTok, safeCtx, safeThreads, cb)
                when (err) {
                    "" -> {}
                    "ERR_CTX" -> note = "Girdi bağlama sığmadı. Ayarlardan bağlamı artırın veya girdiyi küçültün."
                    else -> note = "Hata: $err"
                }
                if (reply.text.isNotBlank()) db.addMsg("assistant", reply.text)
            } catch (t: Throwable) { note = "Üretim hatası: ${t.message}" }
            finally {
                status = if (note.isNotEmpty()) note else "Hazır: $loaded"
                busy = false
            }
        }
    }

    // ---------- Hafıza ----------
    fun refreshNotes() { notes.clear(); notes.addAll(db.notes()) }
    fun addNote(t: String) { if (t.isNotBlank()) { db.addNote(t.trim()); refreshNotes() } }
    fun delNote(id: Long) { db.delNote(id); refreshNotes() }
    fun search(q: String) { searchResults.clear(); if (q.isNotBlank()) searchResults.addAll(db.search(q)) }
    fun clearHistory() { db.clearMessages(); messages.clear() }

    override fun onCleared() { if (handle != 0L) bridge.nativeFree(handle); super.onCleared() }
}
