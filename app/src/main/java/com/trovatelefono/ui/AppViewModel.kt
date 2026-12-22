package com.trovatelefono.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.trovatelefono.EventLog
import com.trovatelefono.OwnerCredentials
import com.trovatelefono.Store
import com.trovatelefono.backend.Backend
import com.trovatelefono.backend.Command
import com.trovatelefono.backend.CommandType
import com.trovatelefono.backend.DeviceState
import com.trovatelefono.pairing.LanPairing
import com.trovatelefono.pairing.PairingHostInfo
import com.trovatelefono.pairing.PairingProtocol
import com.trovatelefono.service.TrackerService
import com.trovatelefono.service.Watchdog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface HostState {
    data object Idle : HostState
    data class Waiting(val pin: String, val address: String?, val port: Int?) : HostState
    data class Done(val deviceName: String) : HostState
    data class Failed(val message: String) : HostState
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    private val pairing = LanPairing(app)

    /** Incrementato quando cambia la registrazione o la configurazione, per ricreare i flussi. */
    private val version = MutableStateFlow(0)
    val registered = MutableStateFlow(store.isRegistered)

    val message = MutableStateFlow<String?>(null)

    val devices: StateFlow<List<DeviceState>?> = version.flatMapLatest {
        val backend = backend() ?: return@flatMapLatest flow<List<DeviceState>?> { emit(null) }
        flow<List<DeviceState>?> {
            runCatching { backend.signIn() }.onFailure { message.value = "Accesso al server: ${it.message}" }
            backend.devices().catch { message.value = "Errore del database: ${it.message}" }.collect { emit(it) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun backend() = Backend.get(getApplication(), store.firebase, store.group)

    private fun changed() {
        registered.value = store.isRegistered
        version.value++
        if (store.isRegistered) {
            TrackerService.stop(getApplication())
            TrackerService.start(getApplication())
            Watchdog.schedule(getApplication())
        }
    }

    fun createOwner(ownerName: String) {
        store.createOwner(ownerName)
        changed()
    }

    fun onConfigChanged() = changed()

    fun send(device: DeviceState, type: CommandType) {
        val backend = backend() ?: return
        viewModelScope.launch {
            EventLog.log("Invio $type a ${device.name}")
            runCatching {
                backend.signIn()
                backend.send(device.deviceId, Command(type, store.deviceId, store.deviceName, System.currentTimeMillis()))
            }.onSuccess {
                message.value = when (type) {
                    CommandType.RING -> "Squillo inviato a ${device.name}"
                    CommandType.STOP_RING -> "Stop inviato a ${device.name}"
                    CommandType.LOCATE -> "Richiesta posizione inviata a ${device.name}"
                }
            }.onFailure {
                EventLog.log("Invio $type a ${device.name} non riuscito", it)
                message.value = "Invio non riuscito: ${it.message}"
            }
        }
    }

    fun forget(device: DeviceState) {
        val backend = backend() ?: return
        viewModelScope.launch {
            runCatching { backend.removeDevice(device.deviceId) }
                .onFailure { message.value = "Rimozione non riuscita: ${it.message}" }
        }
    }

    fun leave() {
        val backend = backend()
        val id = store.deviceId
        viewModelScope.launch {
            runCatching { backend?.removeDevice(id) }
            TrackerService.stop(getApplication())
            store.leave()
            changed()
        }
    }

    // --- Registrazione: lato dispositivo già registrato ---

    val hostState = MutableStateFlow<HostState>(HostState.Idle)
    private var hostJob: Job? = null

    fun startHosting() {
        val creds = store.credentials() ?: return
        hostJob?.cancel()
        val pin = PairingProtocol.newPin()
        val address = pairing.localAddress()
        hostState.value = HostState.Waiting(pin, address, null)
        hostJob = viewModelScope.launch {
            try {
                val joiner = pairing.host(store.deviceName.take(40), pin, creds.toJson()) { port ->
                    hostState.value = HostState.Waiting(pin, address, port)
                }
                EventLog.log("Registrato un nuovo dispositivo: ${joiner.deviceName}")
                hostState.value = HostState.Done(joiner.deviceName)
            } catch (e: PairingProtocol.WrongPinException) {
                hostState.value = HostState.Failed("PIN errato. Per sicurezza la sessione è stata chiusa: riprova.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                hostState.value = HostState.Failed("Registrazione non riuscita: ${e.message}")
            }
        }
    }

    fun stopHosting() {
        hostJob?.cancel()
        hostState.value = HostState.Idle
    }

    // --- Registrazione: lato nuovo dispositivo ---

    fun discover(): Flow<List<PairingHostInfo>> =
        runCatching { pairing.discover() }.getOrElse { emptyFlow() }.catch { emit(emptyList()) }

    val joining = MutableStateFlow(false)

    fun join(host: String, port: Int, pin: String) {
        joining.value = true
        viewModelScope.launch {
            try {
                val json = pairing.join(host, port, pin.trim(), PairingProtocol.Joiner(store.deviceId, store.deviceName))
                val creds = OwnerCredentials.fromJson(json)
                store.join(creds)
                EventLog.log("Questo dispositivo è stato registrato")
                message.value = "Registrato al proprietario ${creds.ownerName}"
                changed()
            } catch (e: PairingProtocol.WrongPinException) {
                message.value = "PIN errato: sull'altro dispositivo avvia di nuovo \"Aggiungi dispositivo\"."
            } catch (e: Exception) {
                EventLog.log("Registrazione non riuscita", e)
                message.value = "Registrazione non riuscita: ${e.message}"
            } finally {
                joining.value = false
            }
        }
    }
}
