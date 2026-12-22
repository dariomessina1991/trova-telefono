plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Configurazione Firebase opzionale al momento della compilazione (variabili d'ambiente
// o gradle.properties). Se manca, si inserisce nell'app sul primo dispositivo e viene
// passata agli altri durante la registrazione.
fun cfg(name: String): String =
    (System.getenv(name) ?: (project.findProperty(name) as String?) ?: "").replace("\"", "")

android {
    namespace = "com.trovatelefono"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trovatelefono"
        minSdk = 26
        targetSdk = 35
        // In CI il numero di build cresce a ogni esecuzione, così ogni APK si installa sopra il precedente.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.plus(100) ?: 1
        versionName = "0.2.0"

        buildConfigField("String", "FIREBASE_API_KEY", "\"${cfg("FIREBASE_API_KEY")}\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"${cfg("FIREBASE_APP_ID")}\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${cfg("FIREBASE_PROJECT_ID")}\"")
        buildConfigField("String", "FIREBASE_DB_URL", "\"${cfg("FIREBASE_DB_URL")}\"")
    }

    // Chiave di firma fissa, salvata nel repository (privato): ogni nuova versione ha la stessa
    // firma e si installa sopra la precedente senza disinstallare né rifare la registrazione.
    // Prima si usava la chiave di debug generata a caso su ogni macchina di CI.
    signingConfigs {
        create("fissa") {
            storeFile = rootProject.file("keystore/trovatelefono.jks")
            storePassword = "trovatelefono"
            keyAlias = "trovatelefono"
            keyPassword = "trovatelefono"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fissa")
        }
        debug {
            signingConfig = signingConfigs.getByName("fissa")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)
    implementation(libs.play.services.location)
    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    // Su JVM org.json di Android è solo uno stub: usiamo la libreria vera nei test.
    testImplementation(libs.org.json)
}
