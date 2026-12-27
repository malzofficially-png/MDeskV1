package com.phoneuse.live

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.R
import com.phoneuse.overlay.reactionForLive
import com.phoneuse.ui.avatar.MalzAvatar
import com.phoneuse.service.PhoneUseAccessibilityService

class LiveActivity : ComponentActivity() {
    private val prefs by lazy { LivePrefs(this) }
    private var pendingTrain = false
    private var systemConsent by mutableStateOf(false)
    private var warning by mutableStateOf("")
    private var batteryExempt by mutableStateOf(false)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (allowed()) launchLive(pendingTrain)
        else warning = "Benarkan mic dan notifikasi untuk kawalan sesi Live."
    }
    private fun allowed() = required().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun refreshBattery() {
        batteryExempt = getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        val pkg = Uri.parse("package:$packageName")
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
    }
    private fun required() = if (Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.RECORD_AUDIO)

    private fun launchLive(train: Boolean) {
        warning = ""
        if (!allowed()) {
            pendingTrain = train
            permission.launch(required())
            return
        }
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            warning = "Aktifkan notifikasi MDeskV1 untuk kawalan mic."
            return
        }
        runCatching {
            startForegroundService(Intent(this, LiveService::class.java).setAction(LiveService.START)
                .putExtra(LiveService.TRAIN, train).putExtra(LiveService.SYSTEM, !train && systemConsent))
        }.onFailure { warning = "Sesi tak dapat dimulakan. Buka semula halaman ini." }
    }

    override fun onResume() {
        super.onResume()
        refreshBattery()
    }

    override fun onStart() {
        super.onStart()
        Live.panelVisible.value = true
    }
    override fun onStop() {
        Live.panelVisible.value = false
        if (Live.state.value.phase == Phase.TRAIN) Live.service?.finishSession("Latihan dibatalkan.")
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_PhoneUse)
        super.onCreate(savedInstanceState)
        refreshBattery()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF9AD7FF), surface = Color(0xFF101E36))) {
                Panel()
            }
        }
    }

    @Composable
    private fun Panel() {
        val state by Live.state.collectAsState()
        val connected by PhoneUseAccessibilityService.connected.collectAsState()
        val accent = Color(0xFFB6D7FF)
        val muted = Color(0xFFB6C9DE)
        val title = Color(0xFFF1F7FF)
        var mode by remember { mutableStateOf(prefs.mode) }
        var language by remember { mutableStateOf(prefs.language) }
        var trained by remember { mutableStateOf(prefs.profile() != null) }
        var read by remember { mutableStateOf(prefs.read) }
        var backToWake by remember { mutableStateOf(prefs.returnToWake) }
        var reduced by remember { mutableStateOf(prefs.reduced) }
        var silence by remember { mutableIntStateOf(prefs.silence) }
        var threshold by remember { mutableIntStateOf(prefs.threshold) }
        var size by remember { mutableIntStateOf(prefs.size) }
        var opacity by remember { mutableIntStateOf(prefs.opacity) }
        var collapse by remember { mutableIntStateOf(prefs.collapse) }
        var details by remember { mutableStateOf(false) }
        val local = remember { Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this@LiveActivity) }
        val editing = !state.active || state.paused
        val capturing = state.micShown
        val answerScroll = rememberScrollState()
        LaunchedEffect(state.answer) {
            if (state.answer.isEmpty()) answerScroll.scrollTo(0)
            else if (!answerScroll.isScrollInProgress && answerScroll.maxValue - answerScroll.value < 160) {
                withFrameNanos { }
                if (!answerScroll.isScrollInProgress) answerScroll.scrollTo(answerScroll.maxValue)
            }
        }
        LaunchedEffect(state.active) {
            if (!state.active) {
                mode = prefs.mode
                trained = prefs.profile() != null
            }
        }
        val reaction = reactionForLive(state)
        Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF193573), Color(0xFF0E1A34), Color(0xFF0B1224))))
            .safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MDeskV1   ·   Live", fontWeight = FontWeight.Bold, color = accent, letterSpacing = 2.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { finish() }) { Text("Kembali") }
            }
            Card(shape = RoundedCornerShape(26.dp), colors = CardDefaults.cardColors(containerColor = Color(0xE617284B)),
                border = BorderStroke(1.dp, Color(0x555EBAFF))) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MalzAvatar(reaction, Modifier.size(82.dp), contentDescription = "MDeskV1")
                        Column(Modifier.padding(start=12.dp)) {
                            Text(state.phase.label, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = title)
                            Text(state.note.ifBlank { if (state.active) language else "Pilih mod dan bahasa, kemudian tekan Mulakan Live." }, color = accent)
                        }
                    }
                    if (state.active) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).background(if (capturing) Color(0xFF63F5B0) else Color(0xFF6C819B), CircleShape))
                        Text(
                            if (capturing) "MIC AKTIF" else "Mic berehat",
                            color = if (capturing) Color(0xFF9BFFD0) else muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                        )
                    }
                    if (capturing) LinearProgressIndicator(progress = { state.level },
                        modifier = Modifier.fillMaxWidth().height(4.dp), color = accent, trackColor = Color(0xFF233F60))
                    if (state.question.isNotBlank()) Text(state.question, color = accent)
                    if (state.answer.isNotBlank()) SelectionContainer {
                        Text(state.answer, fontSize = size.sp, color = title, modifier = Modifier.heightIn(max=210.dp).verticalScroll(answerScroll))
                    }
                    state.latencyMs?.let { Text("Teks pertama · $it ms", color=muted, fontSize=12.sp) }
                }
            }
            if (warning.isNotEmpty()) Text(warning, color=Color(0xFFFFB6A6))
            if (state.active && !state.paused) {
                if (state.phase != Phase.TRAIN) {
                    Button(onClick={ Live.service?.talk() }, modifier=Modifier.fillMaxWidth()) {
                        Text(if (state.phase == Phase.SPEAK) "Celah dan bercakap" else if (state.responds) "Batal" else "Cakap")
                    }
                    OutlinedButton(onClick={ Live.service?.pause() }, modifier=Modifier.fillMaxWidth()) { Text("Jeda mic") }
                }
                Text("Tekan Home untuk terus guna Live di aplikasi lain. Jeda untuk tukar tetapan.", color=muted)
            }
            if (state.active) {
                TextButton(onClick={ Live.service?.finishSession() }, modifier=Modifier.fillMaxWidth()) {
                    Text("Hentikan Live", color=Color(0xFFFFB6A6))
                }
            }
            if (!connected) {
                Text("Bubble memerlukan servis Accessibility MDeskV1. Tanpanya, jawapan masih boleh dibaca di sini.", color=muted)
                OutlinedButton(onClick={ startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Buka Accessibility") }
            }
            if (editing) {
                Row(Modifier.fillMaxWidth().background(Color(0xFF101F34), RoundedCornerShape(16.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(if (batteryExempt) "Baterai tanpa had" else "Baterai dihadkan sistem", color = title, fontWeight = FontWeight.Bold)
                        Text(
                            if (batteryExempt) "MDeskV1 dikecualikan daripada pengoptimuman bateri. Sasaran sedia 24 jam bergantung pada peranti."
                            else "Kecualikan MDeskV1 daripada pengoptimuman bateri supaya mic latar tidak dipotong sistem.",
                            color = muted, fontSize = 12.sp,
                        )
                    }
                    TextButton(onClick = { requestBatteryExemption() }) { Text(if (batteryExempt) "Tetapan" else "Kecualikan") }
                }
                Text("Cara mendengar", fontWeight = FontWeight.Bold, color=title, fontSize=19.sp)
                val modes = listOf(Mode.TAP to "Ketuk untuk bercakap", Mode.WAKE to "Hey Malz", Mode.CHAT to "Sembang berterusan")
                for ((choice,label) in modes) {
                    val enabled = choice != Mode.CHAT || Build.VERSION.SDK_INT >= 33
                    val select = { mode = choice; prefs.mode = choice }
                    Row(Modifier.fillMaxWidth().background(if (mode == choice) Color(0xFF213F61) else Color(0xFF101F34),
                        RoundedCornerShape(16.dp)).clickable(enabled=enabled) { select() }, verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(selected=mode==choice, onClick=select, enabled=enabled)
                        Text(if (enabled) label else "$label · Android 13+", color=if (enabled) title else muted)
                    }
                }
                Text(when(mode) {
                    Mode.CHAT -> "Setiap ayat yang dikesan, termasuk suara sekitar, boleh dihantar kepada model. Mic berehat semasa AI menjawab dan apabila skrin dikunci."
                    Mode.WAKE -> "Sebut “Hey Malz”, berhenti sekejap, kemudian tunggu status Mendengar sebelum bertanya. Pengesanan tempatan boleh tersilap. Semasa terkunci, hanya kata panggil diproses."
                    else -> "Mic hanya dibuka selepas kau ketuk Cakap."
                }, color=muted)
                if (mode != Mode.TAP) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick={ launchLive(true) }) { Text(if (trained) "Latih semula" else "Latih Hey Malz · 3 kali") }
                        if (trained) TextButton(onClick={ prefs.save(emptyList()); trained=false; backToWake=false; prefs.returnToWake=false }) { Text("Padam") }
                    }
                    Text("Latihan menyimpan corak bunyi pada telefon. Audio mentah tidak disimpan.", color=muted, fontSize=13.sp)
                    if (mode == Mode.CHAT && trained) Toggle("Kembali ke Hey Malz selepas 60s senyap", backToWake) {
                        backToWake=it; prefs.returnToWake=it
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for ((tag,name) in listOf("ms-MY" to "BM", "id-ID" to "ID", "en-US" to "EN")) {
                        FilterChip(selected=language==tag, onClick={language=tag; prefs.language=tag}, label={Text(name)})
                    }
                }
                Text(if (local) "Pengecaman tempatan tersedia. Sokongan bahasa ikut pek telefon." else
                    "Pengecaman tempatan tiada. Pilih enjin sistem jika bersetuju.", color=muted)
                Toggle("Benarkan enjin sistem yang mungkin menghantar suara ke awan", systemConsent) { systemConsent=it }
                Toggle("Bacakan jawapan dengan suara telefon", read) { read=it; prefs.read=it }
                Text("Transkrip muktamad dihantar ke model pilihan kau dan boleh menggunakan kuota. Enam pertukaran terakhir dalam memori sehingga Live dihentikan. Sembang suara tidak menjalankan tindakan telefon.", color=muted, fontSize=13.sp)
                Button(enabled=(local || systemConsent) && (mode != Mode.WAKE || trained),
                    onClick={ launchLive(false) }, modifier=Modifier.fillMaxWidth().height(54.dp)) {
                    Text(if (state.active) "Sambung Live" else "Mulakan Live", fontWeight=FontWeight.Bold)
                }
                TextButton(onClick={ details = !details }) { Text(if (details) "Tutup tetapan tambahan" else "Tetapan suara dan bubble") }
                if (details) {
                    SliderRow("Jeda akhir ayat · $silence ms", silence, 400, 1600, 200) { silence=it; prefs.silence=it }
                    SliderRow("Kepekaan Hey Malz · $threshold", threshold, 26, 50, 2) { threshold=it; prefs.threshold=it }
                    SliderRow("Saiz teks · $size sp", size, 14, 22, 1) { size=it; prefs.size=it }
                    SliderRow("Kelegapan panel · $opacity%", opacity, 72, 100, 1) { opacity=it; prefs.opacity=it }
                    SliderRow("Kecilkan automatik · " + if (collapse==0) "Mati" else "$collapse s", collapse, 0, 60, 5) { collapse=it; prefs.collapse=it }
                    Toggle("Kurangkan gerakan", reduced) { reduced=it; prefs.reduced=it }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    @Composable
    private fun Toggle(label:String, value:Boolean, change:(Boolean)->Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f).padding(end=12.dp), color=Color.White)
            Switch(checked=value, onCheckedChange=change)
        }
    }
    @Composable
    private fun SliderRow(label:String, value:Int, min:Int, max:Int, step:Int, change:(Int)->Unit) {
        Text(label, color=Color.White)
        Slider(value=value.toFloat(), onValueChange={ change(it.toInt()) }, valueRange=min.toFloat()..max.toFloat(),
            steps=(max-min)/step-1)
    }
}
