package com.trovatelefono

import org.json.JSONObject

/** Legge i parametri necessari dal file google-services.json scaricato dalla console Firebase. */
object GoogleServicesParser {
    fun parse(json: String, packageName: String): FirebaseConfig {
        val o = JSONObject(json)
        val project = o.getJSONObject("project_info")
        val clients = o.getJSONArray("client")
        var client: JSONObject? = null
        for (i in 0 until clients.length()) {
            val c = clients.getJSONObject(i)
            val pkg = c.getJSONObject("client_info").optJSONObject("android_client_info")?.optString("package_name")
            if (pkg == packageName) client = c
        }
        client ?: throw IllegalArgumentException(
            "Nel file manca un'app Android con pacchetto $packageName: aggiungila nella console Firebase",
        )
        val dbUrl = project.optString("firebase_url")
        require(dbUrl.isNotBlank()) { "Nel file manca l'indirizzo del Realtime Database: crealo nella console e riscarica il file" }
        return FirebaseConfig(
            apiKey = client.getJSONArray("api_key").getJSONObject(0).getString("current_key"),
            appId = client.getJSONObject("client_info").getString("mobilesdk_app_id"),
            projectId = project.getString("project_id"),
            dbUrl = dbUrl,
        )
    }
}
