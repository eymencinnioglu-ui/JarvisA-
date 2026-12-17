package com.jarvis.ai

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.io.File

private const val DEFAULT_URL =
    "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf"

@Composable
fun JarvisApp(vm: ChatViewModel) {
    val dark = when (vm.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        var tab by remember { mutableIntStateOf(0) }
        val titles = listOf("Sohbet", "Modeller", "Hafıza", "Ayarlar")
        Scaffold(bottomBar = {
            NavigationBar {
                titles.forEachIndexed { i, t ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = {}, label = { Text(t) })
                }
            }
        }) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> ChatScreen(vm)
                    1 -> ModelsScreen(vm)
                    2 -> MemoryScreen(vm)
                    else -> SettingsScreen(vm, dark)
                }
            }
        }
    }
}

@Composable
fun ChatScreen(vm: ChatViewModel) {
    val ctx = LocalContext.current
    var input by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::attach) }
    val list = rememberLazyListState()
    LaunchedEffect(vm.messages.size, vm.messages.lastOrNull()?.text?.length) {
        if (vm.messages.isNotEmpty()) list.scrollToItem(vm.messages.size - 1)
    }
    Column(Modifier.fillMaxSize()) {
        Text(
            vm.status + "  |  Boş RAM: ${DeviceGuard.availMb(ctx)} MB",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp)
        )
        LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp), state = list) {
            items(vm.messages) { Bubble(it) }
        }
        vm.attachName?.let { Text("Ek: $it", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !vm.busy) { Text("Ek") }
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 5, placeholder = { Text("Mesaj") })
            Spacer(Modifier.width(6.dp))
            if (vm.busy) Button(onClick = { vm.stop() }) { Text("Dur") }
            else Button(onClick = { vm.send(input); input = "" }) { Text("Gönder") }
        }
    }
}

@Composable
fun Bubble(m: UiMsg) {
    val user = m.role == "user"
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Surface(
            color = if (user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(10.dp)) {
                if (m.text.isBlank()) Text("…")
                m.text.split("```").forEachIndexed { i, part ->
                    if (i % 2 == 0) { if (part.isNotBlank()) Text(part.trim()) } else CodeBlock(part.substringAfter('\n', part))
                }
            }
        }
    }
}

@Composable
fun CodeBlock(code: String) {
    val clip = LocalClipboardManager.current
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        Column(Modifier.padding(8.dp)) {
            Text(code.trimEnd(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.horizontalScroll(rememberScrollState()))
            TextButton(onClick = { clip.setText(AnnotatedString(code.trimEnd())) }) { Text("Kopyala") }
        }
    }
}

@Composable
fun ModelsScreen(vm: ChatViewModel) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf(DEFAULT_URL) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importModel) }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(vm.status)
                Text("Boş RAM: ${DeviceGuard.availMb(ctx)} MB", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !vm.busy) { Text("GGUF dosyası ekle") }
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("İndirme bağlantısı (https, .gguf)") })
                Button(onClick = { vm.download(url) }, enabled = !vm.busy) { Text("İndir") }
                Text(
                    "Varsayılan: Qwen2.5-Coder-1.5B-Instruct Q4_K_M (~1.1 GB, Apache-2.0). " +
                    "Başka model eklerken lisansını model sayfasından kontrol edin. 3 GB RAM için 0.5B–1.5B Q4 modeller önerilir.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        items(vm.models.toList()) { f: File ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(f.name)
                    Text("${f.length() / 1048576} MB • tahmini RAM: ${DeviceGuard.estimateMb(f.length(), vm.nCtx)} MB",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.load(f) }, enabled = !vm.busy && vm.loaded != f.name) {
                            Text(if (vm.loaded == f.name) "Yüklü" else "Yükle")
                        }
                        if (vm.loaded == f.name) OutlinedButton(onClick = { vm.unload() }, enabled = !vm.busy) { Text("Boşalt") }
                        TextButton(onClick = { vm.delete(f) }, enabled = !vm.busy) { Text("Sil") }
                    }
                }
            }
        }
    }
}

@Composable
fun MemoryScreen(vm: ChatViewModel) {
    var note by remember { mutableStateOf("") }
    var q by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Notlar (proje bilgisi, tercih, karar). Her sohbete sistem mesajı olarak eklenir (son 10).",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Yeni not") })
                Button(onClick = { vm.addNote(note); note = "" }) { Text("Kaydet") }
            }
        }
        items(vm.notes.toList()) { (id, t) ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t, Modifier.weight(1f))
                    TextButton(onClick = { vm.delNote(id) }) { Text("Sil") }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HorizontalDivider()
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Eski konuşmalarda ara") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.search(q) }) { Text("Ara") }
                    OutlinedButton(onClick = { vm.clearHistory() }) { Text("Geçmişi sil") }
                }
            }
        }
        items(vm.searchResults.toList()) { m ->
            Text("${if (m.role == "user") "Sen" else "Jarvis"}: ${m.text.take(300)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun <T> Choices(label: String, options: List<T>, cur: T, onPick: (T) -> Unit) {
    Text(label)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o ->
            if (o == cur) Button(onClick = { onPick(o) }) { Text("$o") }
            else OutlinedButton(onClick = { onPick(o) }) { Text("$o") }
        }
    }
}

@Composable
fun SettingsScreen(vm: ChatViewModel, dark: Boolean) {
    val ctx = LocalContext.current
    val crash = remember { File(ctx.filesDir, "logs/crash.txt").takeIf { it.exists() }?.readText()?.takeLast(1500) }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Koyu tema", Modifier.weight(1f))
            Switch(checked = dark, onCheckedChange = { vm.setTheme(if (it) 2 else 1) })
        }
        Choices("Bağlam uzunluğu (token)", listOf(512, 1024, 2048), vm.nCtx) { vm.setCtx(it) }
        Choices("İş parçacığı sayısı", listOf(1, 2), vm.threads) { vm.setThreads(it) }
        Choices("En fazla yanıt uzunluğu (token)", listOf(128, 256, 512), vm.maxTok) { vm.setMaxTok(it) }
        Text("Düşük donanım için güvenli başlangıç: 1024 bağlam, 1-2 iş parçacığı, 256 yanıt tokeni. Büyük değerler RAM ve ısıyı artırabilir.",
            style = MaterialTheme.typography.bodySmall)
        Text("Son çökme kaydı:", style = MaterialTheme.typography.titleSmall)
        Text(crash ?: "Kayıt yok", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
