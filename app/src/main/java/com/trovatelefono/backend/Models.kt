package com.trovatelefono.backend

import org.json.JSONObject

/** Da dove viene la posizione, dal più al meno preciso. */
enum class LocationSource(val label: String) {
    GPS("GPS"), NETWORK("rete Wi-Fi/celle"), LAST_KNOWN("ultima nota"), IP("indirizzo IP"), NONE("non disponibile")
}

/** Stato che ogni dispositivo pubblica (cifrato) per gli altri del gruppo. */
data class DeviceState(
    val deviceId: String,
    val name: String,
    val lat: Double?,
    val lon: Double?,
    val accuracyMeters: Float?,
    val source: LocationSource,
    val locationTime: Long?,
    val batteryPercent: Int?,
    val charging: Boolean,
    val network: String?,
    val locationEnabled: Boolean,
    val place: String?,
    val updatedAt: Long,
    val ringing: Boolean = false,
    val appVersion: String? = null,
) {
    fun toJson(): String = JSONObject().apply {
        put("id", deviceId)
        put("name", name)
        lat?.let { put("lat", it) }
        lon?.let { put("lon", it) }
        accuracyMeters?.let { put("acc", it.toDouble()) }
        put("src", source.name)
        locationTime?.let { put("locTime", it) }
        batteryPercent?.let { put("bat", it) }
        put("chg", charging)
        network?.let { put("net", it) }
        put("locOn", locationEnabled)
        place?.let { put("place", it) }
        put("t", updatedAt)
        put("ring", ringing)
        appVersion?.let { put("ver", it) }
    }.toString()

    companion object {
        fun fromJson(s: String): DeviceState {
            val o = JSONObject(s)
            fun d(k: String) = if (o.has(k)) o.getDouble(k) else null
            return DeviceState(
                deviceId = o.getString("id"),
                name = o.optString("name"),
                lat = d("lat"),
                lon = d("lon"),
                accuracyMeters = d("acc")?.toFloat(),
                source = runCatching { LocationSource.valueOf(o.getString("src")) }.getOrDefault(LocationSource.NONE),
                locationTime = if (o.has("locTime")) o.getLong("locTime") else null,
                batteryPercent = if (o.has("bat")) o.getInt("bat") else null,
                charging = o.optBoolean("chg"),
                network = if (o.has("net")) o.getString("net") else null,
                locationEnabled = o.optBoolean("locOn", true),
                place = if (o.has("place")) o.getString("place") else null,
                updatedAt = o.getLong("t"),
                ringing = o.optBoolean("ring"),
                appVersion = if (o.has("ver")) o.getString("ver") else null,
            )
        }
    }
}

/** Comandi che un dispositivo può inviare a un altro. */
enum class CommandType { RING, STOP_RING, LOCATE }

data class Command(val type: CommandType, val fromDeviceId: String, val fromName: String, val sentAt: Long) {
    fun toJson(): String = JSONObject()
        .put("type", type.name).put("from", fromDeviceId).put("fromName", fromName).put("t", sentAt).toString()

    companion object {
        /** Un comando più vecchio di così viene ignorato (es. telefono rimasto spento a lungo). */
        const val MAX_AGE_MS = 10 * 60 * 1000L

        fun fromJson(s: String): Command {
            val o = JSONObject(s)
            return Command(CommandType.valueOf(o.getString("type")), o.getString("from"), o.optString("fromName"), o.getLong("t"))
        }
    }
}
