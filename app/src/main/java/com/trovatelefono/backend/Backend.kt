package com.trovatelefono.backend

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.trovatelefono.FirebaseConfig
import com.trovatelefono.crypto.GroupCrypto
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Sincronizzazione tramite Firebase Realtime Database.
 *
 * Struttura (tutti i "blob" sono cifrati con la chiave del proprietario):
 *   groups/{groupId}/devices/{deviceId}            = { blob, updatedAt }
 *   groups/{groupId}/commands/{deviceId}/{pushId}  = { blob }
 *
 * Il database tiene una connessione sempre aperta: i comandi (es. "squilla") arrivano
 * in tempo reale finché il servizio in primo piano è attivo, senza bisogno di un server.
 */
class Backend private constructor(private val app: FirebaseApp, private val group: GroupCrypto) {
    private val db = FirebaseDatabase.getInstance(app)
    private val root: DatabaseReference = db.getReference("groups").child(group.groupId)

    suspend fun signIn() {
        val auth = FirebaseAuth.getInstance(app)
        if (auth.currentUser == null) auth.signInAnonymously().await()
    }

    suspend fun publish(state: DeviceState) {
        root.child("devices").child(state.deviceId).setValue(
            mapOf("blob" to group.encrypt(state.toJson()), "updatedAt" to ServerValue.TIMESTAMP),
        ).await()
    }

    suspend fun removeDevice(deviceId: String) {
        root.child("devices").child(deviceId).removeValue().await()
        root.child("commands").child(deviceId).removeValue().await()
    }

    suspend fun send(toDeviceId: String, command: Command) {
        root.child("commands").child(toDeviceId).push()
            .setValue(mapOf("blob" to group.encrypt(command.toJson()))).await()
    }

    /** Tutti i dispositivi del proprietario, aggiornati in tempo reale. */
    fun devices(): Flow<List<DeviceState>> = callbackFlow {
        val ref = root.child("devices")
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                trySend(s.children.mapNotNull { c ->
                    val blob = c.child("blob").getValue(String::class.java) ?: return@mapNotNull null
                    runCatching { DeviceState.fromJson(group.decrypt(blob)) }.getOrNull()
                }.sortedBy { it.name.lowercase() })
            }
            override fun onCancelled(e: DatabaseError) { close(e.toException()) }
        }
        ref.addValueEventListener(l)
        awaitClose { ref.removeEventListener(l) }
    }

    /** Comandi indirizzati a [deviceId]; ognuno viene cancellato appena letto. */
    fun commands(deviceId: String): Flow<Command> = callbackFlow {
        val ref = root.child("commands").child(deviceId)
        val l = object : ChildEventListener {
            override fun onChildAdded(s: DataSnapshot, prev: String?) {
                val blob = s.child("blob").getValue(String::class.java)
                s.ref.removeValue()
                val cmd = blob?.let { runCatching { Command.fromJson(group.decrypt(it)) }.getOrNull() }
                if (cmd != null && System.currentTimeMillis() - cmd.sentAt < Command.MAX_AGE_MS) trySend(cmd)
            }
            override fun onChildChanged(s: DataSnapshot, prev: String?) {}
            override fun onChildRemoved(s: DataSnapshot) {}
            override fun onChildMoved(s: DataSnapshot, prev: String?) {}
            override fun onCancelled(e: DatabaseError) { close(e.toException()) }
        }
        ref.addChildEventListener(l)
        awaitClose { ref.removeEventListener(l) }
    }

    /** Stato della connessione al database. */
    fun connected(): Flow<Boolean> = callbackFlow {
        val ref = db.getReference(".info/connected")
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { trySend(s.getValue(Boolean::class.java) == true) }
            override fun onCancelled(e: DatabaseError) {}
        }
        ref.addValueEventListener(l)
        awaitClose { ref.removeEventListener(l) }
    }

    companion object {
        private const val APP_NAME = "trovatelefono"
        private var cached: Pair<String, Backend>? = null

        /** Restituisce null se Firebase non è configurato o il dispositivo non è registrato. */
        @Synchronized
        fun get(context: Context, config: FirebaseConfig, group: GroupCrypto?): Backend? {
            if (group == null || !config.isComplete) return null
            val key = config.toJson().toString() + group.groupId
            cached?.let { if (it.first == key) return it.second }

            FirebaseApp.getApps(context).firstOrNull { it.name == APP_NAME }?.delete()
            val options = FirebaseOptions.Builder()
                .setApiKey(config.apiKey)
                .setApplicationId(config.appId)
                .setProjectId(config.projectId)
                .setDatabaseUrl(config.dbUrl)
                .build()
            val app = FirebaseApp.initializeApp(context.applicationContext, options, APP_NAME)
            return Backend(app, group).also { cached = key to it }
        }
    }
}
