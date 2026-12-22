package com.trovatelefono

import android.content.Context
import android.os.Build
import com.trovatelefono.crypto.GroupCrypto
import org.json.JSONObject
import java.util.UUID

/** Configurazione del backend Firebase (Realtime Database + accesso anonimo). */
data class FirebaseConfig(val apiKey: String, val appId: String, val projectId: String, val dbUrl: String) {
    val isComplete get() = listOf(apiKey, appId, projectId, dbUrl).all { it.isNotBlank() }

    fun toJson(): JSONObject = JSONObject()
        .put("apiKey", apiKey).put("appId", appId).put("projectId", projectId).put("dbUrl", dbUrl)

    companion object {
        fun fromJson(o: JSONObject) = FirebaseConfig(
            o.optString("apiKey"), o.optString("appId"), o.optString("projectId"), o.optString("dbUrl"),
        )

        val BUILT_IN = FirebaseConfig(
            BuildConfig.FIREBASE_API_KEY, BuildConfig.FIREBASE_APP_ID,
            BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.FIREBASE_DB_URL,
        )
    }
}

/** Ciò che un dispositivo registrato consegna a uno nuovo durante la registrazione. */
data class OwnerCredentials(val secretBase64: String, val ownerName: String, val firebase: FirebaseConfig) {
    fun toJson(): String = JSONObject()
        .put("secret", secretBase64).put("owner", ownerName).put("firebase", firebase.toJson()).toString()

    companion object {
        fun fromJson(s: String): OwnerCredentials {
            val o = JSONObject(s)
            return OwnerCredentials(
                o.getString("secret"), o.optString("owner"), FirebaseConfig.fromJson(o.getJSONObject("firebase")),
            )
        }
    }
}

/** Impostazioni locali del dispositivo. */
class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("trovatelefono", Context.MODE_PRIVATE)

    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null)
            ?: UUID.randomUUID().toString().replace("-", "").take(16).also {
                prefs.edit().putString(KEY_DEVICE_ID, it).apply()
            }

    var deviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, null) ?: "${Build.MANUFACTURER} ${Build.MODEL}"
        set(v) = prefs.edit().putString(KEY_DEVICE_NAME, v.trim()).apply()

    var ownerName: String
        get() = prefs.getString(KEY_OWNER, "") ?: ""
        set(v) = prefs.edit().putString(KEY_OWNER, v.trim()).apply()

    /** Intervallo fra due invii di posizione, in minuti. */
    var intervalMinutes: Int
        get() = prefs.getInt(KEY_INTERVAL, 2)
        set(v) = prefs.edit().putInt(KEY_INTERVAL, v.coerceIn(1, 60)).apply()

    var firebase: FirebaseConfig
        get() = prefs.getString(KEY_FIREBASE, null)?.let { FirebaseConfig.fromJson(JSONObject(it)) }
            ?: FirebaseConfig.BUILT_IN
        set(v) = prefs.edit().putString(KEY_FIREBASE, v.toJson().toString()).apply()

    val group: GroupCrypto?
        get() = prefs.getString(KEY_SECRET, null)?.let { GroupCrypto.fromBase64(it) }

    val isRegistered get() = group != null

    fun createOwner(name: String) {
        ownerName = name
        prefs.edit().putString(KEY_SECRET, GroupCrypto.newOwner().secretBase64()).apply()
    }

    fun credentials(): OwnerCredentials? = group?.let { OwnerCredentials(it.secretBase64(), ownerName, firebase) }

    fun join(c: OwnerCredentials) {
        GroupCrypto.fromBase64(c.secretBase64) // verifica che il segreto sia valido
        ownerName = c.ownerName
        if (c.firebase.isComplete) firebase = c.firebase
        prefs.edit().putString(KEY_SECRET, c.secretBase64).apply()
    }

    fun leave() {
        prefs.edit().remove(KEY_SECRET).remove(KEY_OWNER).apply()
    }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_DEVICE_NAME = "device_name"
        const val KEY_OWNER = "owner"
        const val KEY_SECRET = "group_secret"
        const val KEY_FIREBASE = "firebase"
        const val KEY_INTERVAL = "interval_min"
    }
}
