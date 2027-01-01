plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Oplopend buildnummer uit GitHub Actions; lokaal 1.
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "be.chargercheck.local"
    compileSdk = 35

    defaultConfig {
        applicationId = "be.chargercheck.local"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.6.$buildNumber"
    }

    signingConfigs {
        getByName("debug") {
            // Vaste sleutel, zodat een nieuwe APK over de vorige installeert.
            // Ontbreekt het bestand, dan maakt Gradle zelf een tijdelijke debug-sleutel.
            val fixedKey = file("debug.keystore")
            if (fixedKey.exists()) {
                storeFile = fixedKey
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Bewust geen dependencies: enkel het Android-framework en de Kotlin-stdlib.
