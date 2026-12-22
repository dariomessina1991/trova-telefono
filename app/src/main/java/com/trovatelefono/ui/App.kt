package com.trovatelefono.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.trovatelefono.FirebaseConfig
import com.trovatelefono.GoogleServicesParser
import com.trovatelefono.backend.CommandType
import com.trovatelefono.backend.DeviceState
import com.trovatelefono.backend.LocationSource
import com.trovatelefono.pairing.PairingHostInfo

private enum class Screen { HOME, ADD_DEVICE, SETTINGS, CREATE, JOIN }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrovaTelefonoApp(vm: AppViewModel) {
    val registered by vm.registered.collectAsState()
    var screen by remember { mutableStateOf(Screen.HOME) }
    val snackbar = remember { SnackbarHostState() }
    val msg by vm.message.collectAsState()
    LaunchedEffect(msg) {
        msg?.let { snackbar.showSnackbar(it); vm.message.value = null }
    }
    LaunchedEffect(registered) { screen = Screen.HOME }
    BackHandler(enabled = screen != Screen.HOME) {
        if (screen == Screen.ADD_DEVICE) vm.stopHosting()
        screen = Screen.HOME
    }

    val title = when (screen) {
        Screen.HOME -> if (registered) "I miei dispositivi" else "Trova Telefono"
        Screen.ADD_DEVICE -> "Aggiungi dispositivo"
        Screen.SETTINGS -> "Impostazioni"
        Screen.CREATE -> "Nuovo proprietario"
        Screen.JOIN -> "Registra questo dispositivo"
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (screen != Screen.HOME) {
                        IconButton(onClick = {
                            if (screen == Screen.ADD_DEVICE) vm.stopHosting()
                            screen = Screen.HOME
                        }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
                    }
                },
                actions = {
                    if (screen == Screen.HOME) {
                        if (registered) {
                            IconButton(onClick = { vm.startHosting(); screen = Screen.ADD_DEVICE }) {
                                Icon(Icons.Filled.Add, "Aggiungi dispositivo")
                            }
                        }
                        IconButton(onClick = { screen = Screen.SETTINGS }) { Icon(Icons.Filled.Settings, "Impostazioni") }
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (screen) {
                Screen.HOME -> if (registered) HomeScreen(vm) else WelcomeScreen(
                    onCreate = { screen = Screen.CREATE }, onJoin = { screen = Screen.JOIN },
                )
                Screen.ADD_DEVICE -> AddDeviceScreen(vm)
                Screen.SETTINGS -> SettingsScreen(vm)
                Screen.CREATE -> CreateOwnerScreen(vm)
                Screen.JOIN -> JoinScreen(vm)
            }
        }
    }
}

@Composable
private fun WelcomeScreen(onCreate: () -> Unit, onJoin: () -> Unit) {
    Text("Questo dispositivo non è ancora collegato a nessun proprietario.")
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Primo dispositivo", fontWeight = FontWeight.Bold)
            Text("Crea un nuovo proprietario. Gli altri dispositivi si registreranno avvicinandoli a questo.")
            Button(onClick = onCreate) { Text("Crea un nuovo proprietario") }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hai già un altro dispositivo registrato?", fontWeight = FontWeight.Bold)
            Text("Collega entrambi alla stessa rete Wi-Fi (va bene anche l'hotspot di uno dei due), poi sull'altro tocca \"+\".")
            Button(onClick = onJoin) { Text("Registra questo dispositivo") }
        }
    }
}

@Composable
private fun CreateOwnerScreen(vm: AppViewModel) {
    var owner by remember { mutableStateOf("") }
    var device by remember { mutableStateOf(vm.store.deviceName) }
    var configOk by remember { mutableStateOf(vm.store.firebase.isComplete) }
    OutlinedTextField(owner, { owner = it }, label = { Text("Nome del proprietario") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(device, { device = it }, label = { Text("Nome di questo dispositivo") }, modifier = Modifier.fillMaxWidth())
    if (!configOk) {
        Text(
            "Serve prima il collegamento al server (Firebase). Si configura solo qui: " +
                "gli altri dispositivi lo riceveranno durante la registrazione.",
        )
        FirebaseConfigEditor(vm) { configOk = true }
    }
    Button(
        enabled = owner.isNotBlank() && device.isNotBlank() && configOk,
        onClick = { vm.store.deviceName = device; vm.createOwner(owner) },
    ) { Text("Crea proprietario") }
}

@Composable
private fun JoinScreen(vm: AppViewModel) {
    var device by remember { mutableStateOf(vm.store.deviceName) }
    var pin by remember { mutableStateOf("") }
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<PairingHostInfo?>(null) }
    val hosts by remember { vm.discover() }.collectAsState(initial = emptyList())
    val joining by vm.joining.collectAsState()

    OutlinedTextField(device, { device = it; vm.store.deviceName = it }, label = { Text("Nome di questo dispositivo") }, modifier = Modifier.fillMaxWidth())
    Text("1. Sul dispositivo già registrato tocca \"+\" (Aggiungi dispositivo).")
    Text("2. Scegli qui sotto quel dispositivo e scrivi il PIN che mostra.")

    Text("Dispositivi trovati sulla rete", fontWeight = FontWeight.Bold)
    if (hosts.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.height(20.dp))
            Text("Ricerca in corso…")
        }
    }
    hosts.forEach { h ->
        val isSel = selected == h
        OutlinedButton(onClick = { selected = h }, modifier = Modifier.fillMaxWidth()) {
            Text((if (isSel) "✓ " else "") + "${h.name}  (${h.host})")
        }
    }
    Text("Non compare? Inserisci a mano indirizzo e porta mostrati sull'altro dispositivo:", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(manualHost, { manualHost = it; selected = null }, label = { Text("Indirizzo") }, modifier = Modifier.weight(2f))
        OutlinedTextField(
            manualPort, { manualPort = it.filter(Char::isDigit); selected = null }, label = { Text("Porta") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
    }
    OutlinedTextField(
        pin, { pin = it.filter(Char::isDigit).take(6) }, label = { Text("PIN (6 cifre)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
    )
    val target = selected?.let { it.host to it.port }
        ?: manualPort.toIntOrNull()?.takeIf { manualHost.isNotBlank() }?.let { manualHost.trim() to it }
    Button(enabled = !joining && pin.length == 6 && target != null, onClick = { target?.let { vm.join(it.first, it.second, pin) } }) {
        Text(if (joining) "Registrazione…" else "Registra")
    }
}

@Composable
private fun AddDeviceScreen(vm: AppViewModel) {
    val state by vm.hostState.collectAsState()
    when (val s = state) {
        is HostState.Waiting -> {
            Text("Sul nuovo dispositivo apri Trova Telefono, tocca \"Registra questo dispositivo\" e inserisci questo PIN:")
            Text(s.pin.chunked(3).joinToString(" "), fontSize = 44.sp, fontWeight = FontWeight.Bold)
            Text("I due dispositivi devono essere sulla stessa rete Wi-Fi.", style = MaterialTheme.typography.bodySmall)
            if (s.address != null && s.port != null) {
                Text("Se non viene trovato in automatico: indirizzo ${s.address}, porta ${s.port}", style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.height(20.dp))
                Text("In attesa del nuovo dispositivo…")
            }
        }
        is HostState.Done -> {
            Text("✓ ${s.deviceName} è stato registrato.", fontWeight = FontWeight.Bold)
            Button(onClick = { vm.startHosting() }) { Text("Aggiungi un altro dispositivo") }
        }
        is HostState.Failed -> {
            Text(s.message)
            Button(onClick = { vm.startHosting() }) { Text("Riprova") }
        }
        HostState.Idle -> Button(onClick = { vm.startHosting() }) { Text("Inizia") }
    }
}

@Composable
private fun HomeScreen(vm: AppViewModel) {
    PermissionsCard()
    val devices by vm.devices.collectAsState()
    val list = devices
    if (list == null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.height(20.dp))
            Text("Collegamento al server…")
        }
        return
    }
    if (list.isEmpty()) Text("Nessun dispositivo ha ancora inviato la posizione. Attendi qualche secondo.")
    list.forEach { d -> DeviceCard(vm, d, isMe = d.deviceId == vm.store.deviceId) }
}

@Composable
private fun DeviceCard(vm: AppViewModel, d: DeviceState, isMe: Boolean) {
    val ctx = LocalContext.current
    var confirmForget by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = if (isMe) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(d.name + if (isMe) " (questo)" else "", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(
                "Aggiornato ${DateUtils.getRelativeTimeSpanString(d.updatedAt)}" + (d.appVersion?.let { " · app $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
            )
            if (d.ringing) Text("🔔 Sta squillando", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            val staleMinutes = (System.currentTimeMillis() - d.updatedAt) / 60_000
            if (!isMe && staleMinutes > maxOf(vm.store.intervalMinutes, 10) * 2 + 5) {
                Text(
                    "Nessun segnale da $staleMinutes minuti: su quel telefono l'app potrebbe essere stata chiusa " +
                        "dal sistema, oppure è spento o senza rete. Lo squillo arriverà solo quando torna attivo.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (d.lat != null && d.lon != null) {
                val acc = d.accuracyMeters?.let { if (it >= 1000) " ±${(it / 1000).toInt()} km" else " ±${it.toInt()} m" } ?: ""
                Text("Posizione: ${d.source.label}$acc" + (d.place?.let { " · $it" } ?: ""))
                if (d.source == LocationSource.LAST_KNOWN && d.locationTime != null) {
                    Text("Rilevata ${DateUtils.getRelativeTimeSpanString(d.locationTime)}", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Text("Posizione non disponibile")
            }
            if (!d.locationEnabled) Text("La localizzazione è spenta su questo dispositivo", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            val battery = d.batteryPercent?.let { "Batteria $it%" + if (d.charging) " in carica" else "" } ?: "Batteria ?"
            Text(battery + (d.network?.let { " · $it" } ?: ""))
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (d.lat != null && d.lon != null) {
                    FilledTonalButton(onClick = {
                        val label = Uri.encode(d.name)
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${d.lat},${d.lon}?q=${d.lat},${d.lon}($label)")))
                    }) { Text("Mappa") }
                }
                if (!isMe) {
                    Button(onClick = { vm.send(d, CommandType.RING) }) { Text("Squilla") }
                    OutlinedButton(onClick = { vm.send(d, CommandType.STOP_RING) }) { Text("Stop") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { vm.send(d, CommandType.LOCATE) }) { Text("Aggiorna posizione") }
                if (!isMe) TextButton(onClick = { confirmForget = true }) { Text("Rimuovi") }
            }
        }
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Rimuovere ${d.name}?") },
            text = {
                Text(
                    "Sparisce dall'elenco, ma se l'app è ancora attiva su quel dispositivo tornerà a comparire. " +
                        "Per scollegarlo davvero usa \"Scollega questo dispositivo\" nelle sue impostazioni.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.forget(d); confirmForget = false }) { Text("Rimuovi") } },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun PermissionsCard() {
    val ctx = LocalContext.current
    var status by remember { mutableStateOf(PermissionStatus.read(ctx)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) status = PermissionStatus.read(ctx) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val refresh = { status = PermissionStatus.read(ctx); com.trovatelefono.service.TrackerService.start(ctx) }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    val singleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    if (status.allGood) return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Per funzionare sempre, anche a schermo spento, servono:", fontWeight = FontWeight.Bold)
            if (!status.location) {
                Button(onClick = {
                    locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }) { Text("1. Consenti la posizione") }
            } else if (!status.backgroundLocation && Build.VERSION.SDK_INT >= 29) {
                Text("Scegli \"Consenti sempre\" nella schermata che si apre.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { singleLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) {
                    Text("2. Posizione anche in background")
                }
            }
            if (!status.notifications && Build.VERSION.SDK_INT >= 33) {
                Button(onClick = { singleLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Consenti le notifiche") }
            }
            if (!status.batteryUnrestricted) {
                Button(onClick = {
                    runCatching { settingsLauncher.launch(PermissionStatus.batteryIntent(ctx)) }
                        .onFailure { settingsLauncher.launch(PermissionStatus.appSettingsIntent(ctx)) }
                }) { Text("Togli le limitazioni della batteria") }
            }
            TextButton(onClick = { settingsLauncher.launch(PermissionStatus.appSettingsIntent(ctx)) }) { Text("Apri impostazioni dell'app") }
        }
    }
}

@Composable
private fun SettingsScreen(vm: AppViewModel) {
    val registered by vm.registered.collectAsState()
    var name by remember { mutableStateOf(vm.store.deviceName) }
    var interval by remember { mutableStateOf(vm.store.intervalMinutes.toString()) }
    var confirmLeave by remember { mutableStateOf(false) }

    OutlinedTextField(name, { name = it }, label = { Text("Nome di questo dispositivo") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        interval, { interval = it.filter(Char::isDigit).take(2) }, label = { Text("Invia la posizione ogni (minuti)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = {
        vm.store.deviceName = name
        interval.toIntOrNull()?.let { vm.store.intervalMinutes = it }
        interval = vm.store.intervalMinutes.toString()
        vm.onConfigChanged()
        vm.message.value = "Salvato"
    }) { Text("Salva") }

    if (registered) Text("Proprietario: ${vm.store.ownerName}")
    HorizontalDivider()
    Text("Server (Firebase)", fontWeight = FontWeight.Bold)
    FirebaseConfigEditor(vm) { vm.onConfigChanged() }

    HorizontalDivider()
    Text("Diagnostica", fontWeight = FontWeight.Bold)
    Text(
        "Crea un file con le informazioni sul telefono e il diario degli eventi dell'app, da inviare " +
            "per capire un problema. Non contiene credenziali, chiavi né PIN.",
        style = MaterialTheme.typography.bodySmall,
    )
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            runCatching { com.trovatelefono.Diagnostics.share(ctx) }
                .onFailure { vm.message.value = "Condivisione non riuscita: ${it.message}" }
        }) { Text("Condividi diagnostica") }
        TextButton(onClick = { com.trovatelefono.EventLog.clear(); vm.message.value = "Diario svuotato" }) { Text("Svuota diario") }
    }

    if (registered) {
        HorizontalDivider()
        OutlinedButton(onClick = { confirmLeave = true }) { Text("Scollega questo dispositivo") }
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Scollegare questo dispositivo?") },
            text = { Text("Smetterà di condividere la posizione. Per ricollegarlo dovrai avvicinarlo a un dispositivo registrato.") },
            confirmButton = { TextButton(onClick = { vm.leave(); confirmLeave = false }) { Text("Scollega") } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun FirebaseConfigEditor(vm: AppViewModel, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val current = vm.store.firebase
    var apiKey by remember { mutableStateOf(current.apiKey) }
    var appId by remember { mutableStateOf(current.appId) }
    var projectId by remember { mutableStateOf(current.projectId) }
    var dbUrl by remember { mutableStateOf(current.dbUrl) }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val text = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            GoogleServicesParser.parse(text, ctx.packageName)
        }.onSuccess {
            apiKey = it.apiKey; appId = it.appId; projectId = it.projectId; dbUrl = it.dbUrl
            vm.store.firebase = it
            error = null
            onSaved()
        }.onFailure { error = it.message ?: "File non valido" }
    }

    OutlinedButton(onClick = { picker.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) {
        Text("Carica google-services.json")
    }
    Text("oppure inserisci i valori a mano:", style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(apiKey, { apiKey = it.trim() }, label = { Text("API key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(appId, { appId = it.trim() }, label = { Text("App ID (1:…:android:…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(projectId, { projectId = it.trim() }, label = { Text("Project ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(dbUrl, { dbUrl = it.trim() }, label = { Text("URL del Realtime Database") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val cfg = FirebaseConfig(apiKey, appId, projectId, dbUrl)
    FilledTonalButton(enabled = cfg.isComplete, onClick = {
        if (!dbUrl.startsWith("https://")) {
            error = "L'URL del database deve iniziare con https://"
        } else {
            vm.store.firebase = cfg
            error = null
            onSaved()
            vm.message.value = "Configurazione del server salvata"
        }
    }) { Text("Salva server") }
}
