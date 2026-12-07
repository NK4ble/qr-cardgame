import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Versionsnummer: auf GitHub automatisch die Build-Nummer, lokal 1
val buildNo = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "de.qrkarten.spiel"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.qrkarten.spiel"
        minSdk = 26
        targetSdk = 36
        versionCode = buildNo
        versionName = "1.0.$buildNo"

        // für die Spotify-Anmeldung (Redirect URI qrkartenspiel://callback)
        manifestPlaceholders["redirectSchemeName"] = "qrkartenspiel"
        manifestPlaceholders["redirectHostName"] = "callback"
        manifestPlaceholders["redirectPathPattern"] = ".*"
    }

    signingConfigs {
        create("release") {
            // Der Schlüssel wird beim Bauen auf GitHub aus dem Secret KEYSTORE_BASE64 erzeugt.
            // Lokal in Android Studio: die Datei release.keystore in diesen Ordner (android/app) legen.
            storeFile = file("release.keystore")
            storePassword = "qrkartenspiel"
            keyAlias = "qrkarten"
            keyPassword = "qrkartenspiel"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        getByName("debug") {
            // gleicher Schlüssel, damit der SHA1-Fingerabdruck im Spotify-Dashboard immer passt
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    // Die Oberfläche ist dieselbe Datei wie die Web-App (docs/index.html)
    sourceSets {
        getByName("main") {
            assets.srcDirs("src/main/assets", "../../docs")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Spotify App Remote SDK 0.8.0, wird vom Build-Workflow nach app/libs geladen
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation("com.spotify.android:auth:2.1.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("androidx.webkit:webkit:1.12.1")
}
