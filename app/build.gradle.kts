plugins {
    id("com.android.application")
    // Kotlin bringt AGP 9 selbst mit
}

android {
    namespace = "de.gansklebrig.piks"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.gansklebrig.piks"
        minSdk = 30          // Android 11: Papierkorb des Systems, Blattform der Erlaubnisse
        targetSdk = 35
        val basisVersion = "1.0"
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "0").toInt()
        versionCode = 100 + run
        versionName = "$basisVersion.$run"
        // Handys sind arm64; für den Emulator-Test kommt x86_64 dazu
        manifestPlaceholders["testbau"] = if (System.getenv("PIKS_TEST") == "1") "1" else "0"   // nur im Emulator-Bau: OneDrive-Anzeige mit erfundenem Stand prüfbar
        manifestPlaceholders["klartext"] = if (System.getenv("PIKS_TEST") == "1") "true" else "false"   // nur im Emulator-Bau: nachgebauter OneDrive-Dienst auf 127.0.0.1
        ndk { abiFilters += if (System.getenv("PIKS_TEST") == "1") listOf("x86_64") else listOf("arm64-v8a") }
    }
    androidResources { noCompress += "tflite" }

    // Feste Signatur. Der Schlüssel liegt NIE im Repo (es ist öffentlich), sondern nur als GitHub-Secret PIKSKEY.
    // Fehlt er, wird bloß zur Probe gebaut und nichts veröffentlicht.
    val schluessel = System.getenv("PIKS_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        create("fest") {
            if (schluessel != null) {
                storeFile = schluessel; storePassword = System.getenv("PIKS_PASS"); keyAlias = "piks"; keyPassword = System.getenv("PIKS_PASS")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (schluessel != null) "fest" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Bilderkennung, komplett auf dem Handy (Modelle sind in der App enthalten)
    implementation("com.google.mlkit:image-labeling:17.0.9")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Rechnet die Merkmale, an denen Gesichter wiedererkannt werden
    implementation("com.google.ai.edge.litert:litert:1.4.0")
}
