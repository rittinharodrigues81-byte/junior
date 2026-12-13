plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.bongocat.android"
    compileSdk = 34
    ndkVersion = "26.1.10909125"                          // a versão que o AGP 8.5.2 usa por padrão (fixada para o build ser previsível)
    defaultConfig {
        applicationId = "com.bongocat.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.1"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }          // as duas arquiteturas que o Discord SDK traz para celular
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static") } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    packaging {
        jniLibs {
            useLegacyPackaging = true                        // .so comprimida no APK (download menor)
            pickFirsts += "**/libdiscord_partner_sdk.so"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true            // remove código não usado e encolhe o APK
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")   // assinado com a chave de debug: instala direto
        }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.browser:browser:1.8.0")          // login do Discord (Custom Tabs)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))   // Discord Social SDK (Java) + WebRTC
}

// Confere ANTES de compilar se os arquivos do Discord Social SDK estão no projeto. Só AVISA (não derruba o build):
// o gatinho funciona sem o Discord; no app, a página Discord mostra o motivo se algo faltar.
val verificarDiscordSdk = tasks.register("verificarDiscordSdk") {
    doLast {
        val problemas = mutableListOf<String>()
        val sdk = file("libs/discord_partner_sdk.jar")
        if (!sdk.exists()) problemas += "falta app/libs/discord_partner_sdk.jar"
        else if (java.util.zip.ZipFile(sdk).use { it.getEntry("com/discord/socialsdk/DiscordSocialSdkInit.class") == null })
            problemas += "app/libs/discord_partner_sdk.jar não contém com.discord.socialsdk.DiscordSocialSdkInit"
        if (!file("libs/libwebrtc.jar").exists()) problemas += "falta app/libs/libwebrtc.jar"
        listOf("arm64-v8a", "armeabi-v7a").forEach { abi ->
            if (!file("src/main/jniLibs/$abi/libdiscord_partner_sdk.so").exists()) problemas += "falta app/src/main/jniLibs/$abi/libdiscord_partner_sdk.so"
        }
        if (!file("src/main/cpp/discord/include/discordpp.h").exists()) problemas += "falta app/src/main/cpp/discord/include/discordpp.h"
        if (problemas.isEmpty()) logger.lifecycle("Discord SDK: arquivos conferidos (JAR com as classes, .so arm64/armv7, headers).")
        else logger.warn("ATENÇÃO - Discord SDK incompleto: " + problemas.joinToString("; ") + ". Confira se o .gitignore/upload não descartou *.jar ou *.so.")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verificarDiscordSdk) }
