package com.trovatelefono.pairing

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/** Un dispositivo registrato che sta accettando nuove registrazioni sulla rete locale. */
data class PairingHostInfo(val name: String, val host: String, val port: Int)

/**
 * Registrazione sulla rete locale: l'host apre una porta TCP e si annuncia via NSD (mDNS);
 * il nuovo dispositivo lo trova, si collega e scambia le credenziali con [PairingProtocol].
 */
class LanPairing(context: Context) {
    private val app = context.applicationContext
    private val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager

    /** Indirizzo IPv4 locale, da mostrare per l'inserimento manuale. */
    fun localAddress(): String? = NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    /**
     * Lato host: resta in ascolto finché un dispositivo con il PIN giusto non si registra.
     * [onListening] riceve la porta appena aperta. Un tentativo con PIN errato chiude
     * la sessione (niente tentativi ripetuti sullo stesso PIN).
     */
    suspend fun host(
        serviceName: String, pin: String, payloadJson: String, onListening: (Int) -> Unit,
    ): PairingProtocol.Joiner = withContext(Dispatchers.IO) {
        val multicast = (app.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("trovatelefono").apply { setReferenceCounted(false); acquire() }
        ServerSocket(0).use { server ->
            val reg = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {}
                override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
            }
            val info = NsdServiceInfo().apply {
                this.serviceName = serviceName
                serviceType = SERVICE_TYPE
                port = server.localPort
            }
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg)
            onListening(server.localPort)
            try {
                // accept() è bloccante: se la coroutine viene annullata, chiudiamo il socket.
                val closer = launch {
                    try { awaitCancellation() } finally { runCatching { server.close() } }
                }
                try {
                    server.accept().use { s ->
                        s.soTimeout = 30_000
                        PairingProtocol.runHost(
                            DataInputStream(s.getInputStream().buffered()),
                            DataOutputStream(s.getOutputStream().buffered()),
                            pin, payloadJson,
                        )
                    }
                } finally {
                    closer.cancel()
                }
            } finally {
                runCatching { nsd.unregisterService(reg) }
                multicast.release()
            }
        }
    }

    /** Lato nuovo dispositivo: elenca gli host trovati sulla rete locale. */
    fun discover(): Flow<List<PairingHostInfo>> = callbackFlow {
        val multicast = (app.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("trovatelefono-discover").apply { setReferenceCounted(false); acquire() }
        val found = linkedMapOf<String, PairingHostInfo>()
        trySend(emptyList())
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(found) { found.remove(info.serviceName); trySend(found.values.toList()) }
            }
            override fun onServiceFound(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, code: Int) {}
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val addr = i.host?.hostAddress ?: return
                        synchronized(found) {
                            found[i.serviceName] = PairingHostInfo(i.serviceName, addr, i.port)
                            trySend(found.values.toList())
                        }
                    }
                })
            }
        }
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose {
            runCatching { nsd.stopServiceDiscovery(listener) }
            multicast.release()
        }
    }

    /** Lato nuovo dispositivo: si collega all'host e restituisce il payload ricevuto. */
    suspend fun join(host: String, port: Int, pin: String, me: PairingProtocol.Joiner): String =
        withContext(Dispatchers.IO) {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 10_000)
                s.soTimeout = 30_000
                PairingProtocol.runJoiner(
                    DataInputStream(s.getInputStream().buffered()),
                    DataOutputStream(s.getOutputStream().buffered()),
                    pin, me,
                )
            }
        }

    companion object {
        const val SERVICE_TYPE = "_trovatelefono._tcp."
    }
}
