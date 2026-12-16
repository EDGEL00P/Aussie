package com.aussie.tv.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.aussie.tv.R
import com.aussie.tv.data.ConfigImport
import com.aussie.tv.data.ConfigWatch
import com.aussie.tv.data.DiscoveredService
import com.aussie.tv.data.Net
import com.aussie.tv.data.QrCode
import com.aussie.tv.data.ServiceDiscovery
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.SetupServer
import com.aussie.tv.data.attempt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
fun SetupScreen(
    store: SettingsStore,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var ip by remember { mutableStateOf("127.0.0.1") }
    val url = if (ip == "127.0.0.1") "" else "http://$ip:8765/"
    var running by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf<SetupServer?>(null) }
    var status by remember { mutableStateOf("Setup server is off.") }
    var discovered by remember { mutableStateOf<List<DiscoveredService>>(emptyList()) }
    var discovering by remember { mutableStateOf(false) }
    var urlImport by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var serverJob by remember { mutableStateOf<Job?>(null) }
    val serverMutex = remember { Mutex() }
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    val startFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        ip = withContext(Dispatchers.IO) { SetupServer.wifiIp() }
    }
    LaunchedEffect(url) {
        qr = withContext(Dispatchers.Default) { QrCode.toBitmap(url)?.asImageBitmap() }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val maxBytes = 512 * 1024
                        val buf = ByteArray(8192)
                        val out = ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > maxBytes) return@runCatching ""
                            out.write(buf, 0, n)
                        }
                        out.toString("UTF-8")
                    }.orEmpty()
                }.getOrDefault("")
            }
            if (text.isNotBlank()) {
                runCatching { ConfigImport.extractSettingsObject(text) }
                    .onSuccess { parsed ->
                        store.update { current -> ConfigImport.applyJson(parsed, current) }
                        status = "Settings imported successfully."
                    }
                    .onFailure { status = "The selected file does not contain valid AUSSIE settings. Please choose another file." }
            } else {
                status = "The selected file could not be read."
            }
        }
    }

    // A sub-screen must claim the remote once the tab bar has settled.
    LaunchedEffect(Unit) {
        delay(340)
        runCatching { startFocus.requestFocus() }
        delay(420)
        runCatching { startFocus.requestFocus() }
    }

    // Stopping runs outside the composable scope: a scope cancelled by leaving the
    // screen would drop the stop and leave port 8765 bound.
    fun releaseServer(s: SetupServer?) {
        if (s == null) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            serverMutex.withLock { runCatching { s.stop() } }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            serverJob?.cancel()
            serverJob = null
            val s = server
            server = null
            running = false
            starting = false
            releaseServer(s)
        }
    }

    fun start() {
        if (running || starting) return
        starting = true
        serverJob = scope.launch {
            var created: SetupServer? = null
            try {
                serverMutex.withLock {
                    val currentIp = withContext(Dispatchers.IO) { SetupServer.wifiIp() }
                    ip = currentIp
                    if (currentIp == "127.0.0.1") {
                        status = "The TV has no Wi-Fi address. Connect it to Wi-Fi first."
                        return@withLock
                    }
                    val currentUrl = "http://$currentIp:8765/"
                    val s = SetupServer({ store.current }, { transform -> store.update(transform) }, 8765)
                    created = s
                    val ok = withContext(Dispatchers.IO) { runCatching { s.start(10_000) }.isSuccess }
                    if (ok) {
                        server = s
                        running = true
                        created = null
                        status = "Ready at $currentUrl - PIN ${s.pin}"
                    } else {
                        withContext(NonCancellable + Dispatchers.IO) { runCatching { s.stop() } }
                        created = null
                        status = "Couldn't start the setup server (port 8765 busy). Try again shortly."
                    }
                }
            } catch (cancel: CancellationException) {
                created?.let { s ->
                    withContext(NonCancellable + Dispatchers.IO) { runCatching { s.stop() } }
                }
                throw cancel
            } finally {
                starting = false
            }
        }
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        val s = server
        server = null
        running = false
        status = "The setup server is off."
        releaseServer(s)
    }

    Column(
        modifier.fillMaxSize(),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = TabBarHeight), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(stringResource(R.string.setup_quick), labelCaps(10.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Txt("Set up AUSSIE from your phone", cond(14.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.sp), maxLines = 1)
            }
            BackButton(onBack)
        }

        // Both columns scroll inside the frame, so no control lands off screen.
        Row(
            Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                Modifier
                    .width(340.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(Radii.xl))
                    .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.xl))
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                val qrImage = qr
                if (qrImage != null) {
                    Box(
                        Modifier.size(120.dp).background(PlayerPaper, RoundedCornerShape(Radii.lg)).padding(6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(qrImage, contentDescription = "setup qr", Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Txt(stringResource(R.string.setup_scan_or_visit), labelCaps(10.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Txt(url.ifBlank { "Connect the TV to Wi-Fi first." }, cond(18.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Txt(status, body(17.sp, if (running) MaterialTheme.colorScheme.success else MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 3)
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(Radii.xl))
                    .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.xl))
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton(
                        when {
                            running -> "Stop server"
                            starting -> "Starting…"
                            else -> "Start server"
                        },
                        { if (running) stop() else start() },
                        modifier = Modifier.focusRequester(startFocus),
                        glyph = if (running) Glyph.Close else Glyph.Play,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Txt(
                    if (running) {
                        "The setup server is ready. Open this address on your phone, enter your details, and save. Stop the server when you are finished."
                    } else {
                        "Connect your phone to the same Wi-Fi network, start the server, and open this address."
                    },
                    body(19.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 3,
                )

                Spacer(Modifier.height(14.dp))
                Txt(stringResource(R.string.setup_find_services), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.6.sp), maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton(if (discovering) "Scanning..." else "Scan network", {
                        if (discovering) return@PrimaryButton
                        discovering = true
                        scope.launch {
                            try {
                                discovered = attempt {
                                    ServiceDiscovery.discover()
                                }.getOrDefault(emptyList())
                                status = if (discovered.isEmpty()) "No services were found on this network."
                                else "Found ${discovered.size} service(s). Select one below to save."
                            } finally {
                                discovering = false
                            }
                        }
                    }, glyph = Glyph.Wifi)
                }
                if (discovered.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    discovered.take(4).forEach { svc ->
                        if (svc.name == "Prowlarr") {
                            GhostButton("Use Prowlarr (${svc.url})", {
                                store.update { it.copy(prowlarrUrl = svc.url) }
                                status = "Saved Prowlarr at ${svc.url}. Add its API key in Settings > Streaming."
                            }, glyph = Glyph.Check)
                            Spacer(Modifier.height(4.dp))
                        } else {
                            Txt("${svc.name} - ${svc.url}", labelCaps(10.sp, MaterialTheme.colorScheme.secondary, 1.sp), maxLines = 1)
                        }
                    }
                } else {
                    Spacer(Modifier.height(6.dp))
                    Txt("Scans your network for services such as Prowlarr, Jackett, AIOStreams, and Dispatcharr.", body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2)
                }

                SectionLabel("IMPORT")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("From URL", { urlImport = true }, glyph = Glyph.Download)
                }
                Txt(
                    "This device cannot browse files. Please import settings from a URL instead.",
                    body(17.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                    modifier = Modifier.padding(top = 4.dp),
                    maxLines = 2,
                )
                Spacer(Modifier.height(6.dp))
                Txt(
                    "The URL must return JSON using the same keys as the phone setup form. A file named " +
                        ConfigWatch.FILE_NAME + " in the app's files directory is loaded at startup.",
                    body(17.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 3,
                )

                Spacer(Modifier.height(10.dp))
                Txt(
                    "1. Start the server.  2. Scan the code or open the address on your phone.  3. Fill in the form and save.",
                    body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 3,
                )
            }
        }
    }

    if (urlImport) {
        TextInputDialog(
            title = "Settings URL",
            hint = "https://example.com/aussie-config.json",
            initial = "",
            onDismiss = { urlImport = false },
        ) { value ->
            urlImport = false
            if (value.isBlank()) return@TextInputDialog
            scope.launch {
                attempt { Net.get(value.trim(), timeoutMs = 20_000) }
                    .mapCatching { text ->
                        val parsed = ConfigImport.extractSettingsObject(text)
                        store.update { current -> ConfigImport.applyJson(parsed, current) }
                    }
                    .onSuccess { status = "Settings imported successfully." }
                    .onFailure { status = "No AUSSIE settings were found at that address. Please check the URL and try again." }
            }
        }
    }
}

/** A section divider in the settings rhythm: a quiet caps label over a hairline. */
@Composable
private fun SectionLabel(text: String) {
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, cond(12.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Hairline(Modifier.weight(1f))
    }
    Spacer(Modifier.height(6.dp))
}
