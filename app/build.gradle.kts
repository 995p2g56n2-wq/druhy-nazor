plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "cz.druhynazor"
    compileSdk = 36

    defaultConfig {
        applicationId = "cz.druhynazor.test"
        minSdk = 29
        targetSdk = 36
        versionCode = 112
        versionName = "1.12-zkusebni"
    }

    signingConfigs {
        // Zkušební verzi podepisuje až GitHub novým tajným klíčem (build.yml, „Podepsat novým klíčem“).
        // Starý klíč zkusebni.keystore byl veřejný, proto už v repozitáři není.
        // Klíč pro Google Play. Soubor ani hesla nejsou v repozitáři, dodá je GitHub
        // z tajných hodnot (Settings → Secrets). Bez nich se verze pro Google Play nesestaví.
        create("play") {
            System.getenv("PLAY_KEYSTORE")?.let { storeFile = file(it) }
            storePassword = System.getenv("PLAY_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("PLAY_KEY_ALIAS")
            keyPassword = System.getenv("PLAY_KEY_PASSWORD")
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
        // Verze pro Google Play (balíček .aab)
        getByName("release") {
            signingConfig = signingConfigs.getByName("play")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        // Kontrola kódu nemá zastavit sestavení balíčku pro Google Play
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests.all { it.testLogging { showStandardStreams = true; events("passed", "failed") } }
    }
}

// Zkušební verze z GitHubu zůstává „cz.druhynazor.test“, aby šla dál instalovat přes tu starou.
// Verze v Google Play má vlastní trvalé jméno (po prvním nahrání ho už nejde změnit)
// a číslo verze bez „-zkusebni“.
androidComponents {
    onVariants(selector().withBuildType("release")) { v ->
        v.applicationId.set("cz.postarano.app")
        val name = android.defaultConfig.versionName!!.substringBefore("-")
        v.outputs.forEach { it.versionName.set(name) }
    }
}

dependencies {
    // Modul Dopisy: fotoaparát, který sám najde okraje papíru (stahuje se přes služby Google)
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    // Čtení textu z fotky přímo v telefonu, bez internetu
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Přehrávání videa od rodiny: plynulejší a spolehlivější než VideoView (to se sekalo a zamrzalo)
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    testImplementation("junit:junit:4.13.2")
}
