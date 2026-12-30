import java.io.File
import java.net.URL
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.bdfr.zurvan"
    compileSdk = 35

    // Share zodiac vector catalog with the desktop build without duplicating assets.
    sourceSets.getByName("main").assets.srcDir("../../../picture/zodiac")
    // Bundle the exact same original clock PNGs used by Windows.
    sourceSets.getByName("main").assets.srcDir("../../../picture/clock")
    sourceSets.getByName("main").assets.srcDir("../../../data/occasions")
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/tinyasr/jniLibs"))

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        noCompress += "onnx"
    }

    val deskApiBaseUrl = providers.gradleProperty("ZURVAN_DESK_API_BASE_URL")
        .orElse("https://yztithydgdvydaktuxlw.supabase.co/functions/v1/zurvan-desk-api")
        .get()
    val deskPublishableKey = providers.gradleProperty("ZURVAN_DESK_SUPABASE_PUBLISHABLE_KEY")
        .orElse("sb_publishable_UAKFYbxgWOCVRDDdv_0JLg_oIIiubmT")
        .get()
    val collaborationApiBaseUrl = providers.gradleProperty("ZURVAN_COLLAB_API_BASE_URL")
        .orElse("https://yztithydgdvydaktuxlw.supabase.co/functions/v1/zurvan-collaboration")
        .get()

    defaultConfig {
        applicationId = "com.bdfr.zurvan"
        val issuerPublicKey = providers.gradleProperty("ZURVAN_LICENSE_PUBLIC_KEY_B64")
            .orElse("").get()
        buildConfigField("String", "LICENSE_PUBLIC_KEY_B64", "\"" + issuerPublicKey + "\"")
        minSdk = 26
        targetSdk = 35
        // Override on CI for monotonically increasing installable release builds.
        versionCode = providers.gradleProperty("ZURVAN_VERSION_CODE").orElse("68").get().toInt()
        versionName = providers.gradleProperty("ZURVAN_VERSION_NAME").orElse("0.6.0-beta.9").get()
        buildConfigField(
            "String",
            "DESK_API_BASE_URL",
            "\"$deskApiBaseUrl\""
        )
        buildConfigField(
            "String",
            "DESK_SUPABASE_PUBLISHABLE_KEY",
            "\"$deskPublishableKey\""
        )
        buildConfigField(
            "String",
            "COLLAB_API_BASE_URL",
            "\"$collaborationApiBaseUrl\""
        )
    }

    // These environment variables are supplied by GitHub Actions secrets only.
    // Never put a release keystore or its password in source control.
    val releaseKeystorePath = providers.environmentVariable("ZURVAN_ANDROID_KEYSTORE_PATH").orNull
    val releaseStorePassword = providers.environmentVariable("ZURVAN_ANDROID_STORE_PASSWORD").orNull
    val releaseKeyAlias = providers.environmentVariable("ZURVAN_ANDROID_KEY_ALIAS").orNull
    val releaseKeyPassword = providers.environmentVariable("ZURVAN_ANDROID_KEY_PASSWORD").orNull
    val hasReleaseSigning = listOf(
        releaseKeystorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
    ).all { !it.isNullOrBlank() }

    if (hasReleaseSigning) {
        signingConfigs {
            create("kaliiaRelease") {
                storeFile = file(releaseKeystorePath!!)
                storeType = "PKCS12"
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        getByName("debug") {
            // Use the same persistent signing identity as Release so every CI
            // debug build can update the installed app without signature mismatch.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("kaliiaRelease")
            }
        }
        getByName("release") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("kaliiaRelease")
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

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.01.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    // Keep Fragment newer than 1.3.0 for Activity Result permission handling and release lint.
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}


// Tiny-Ava v2 is bundled into the APK so speech remains fully offline after installation.
// G2P assets are pinned to the upstream Android implementation commit; the TTS model
// is pinned by SHA-256 to the published tiny-ava v2 release.
val tinyAvaModelDir = file("src/main/assets/models")
val prepareTinyAvaModels = tasks.register("prepareTinyAvaModels") {
    val modelFiles = listOf(
        file("$tinyAvaModelDir/tiny-ava-v2.onnx"),
        file("$tinyAvaModelDir/g2p_encoder.onnx"),
        file("$tinyAvaModelDir/g2p_decoder.onnx")
    )
    outputs.files(modelFiles)
    doLast {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun download(url: String, target: File, expectedSha256: String? = null, minimumBytes: Long = 100_000L) {
            if (target.isFile && target.length() >= minimumBytes &&
                (expectedSha256 == null || sha256(target) == expectedSha256)) return
            target.parentFile.mkdirs()
            val partial = File(target.parentFile, target.name + ".part")
            partial.delete()
            URL(url).openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 180_000
                setRequestProperty("User-Agent", "Zurvan-TinyAva-Build")
            }.getInputStream().use { input ->
                partial.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            check(partial.isFile && partial.length() >= minimumBytes) {
                "Tiny-Ava asset download is incomplete: ${target.name}"
            }
            if (expectedSha256 != null) {
                check(sha256(partial) == expectedSha256) {
                    "Tiny-Ava checksum mismatch: ${target.name}"
                }
            }
            check(partial.renameTo(target)) { "Could not install Tiny-Ava asset: ${target.name}" }
        }

        val upstreamCommit = "188fd27c7df8a3672f06ccc172885916256b87e6"
        download(
            "https://huggingface.co/mehdi-hf/tiny-ava/resolve/main/onnx/tiny-ava-v2.onnx",
            file("$tinyAvaModelDir/tiny-ava-v2.onnx"),
            "ee49d4f51882cd7acbcd28ce7ace570e47897018d03db410b6b883bcc818bed2",
            30_000_000L
        )
        download(
            "https://raw.githubusercontent.com/mallahyari/tiny-ava/$upstreamCommit/demo/assets/g2p/g2p_encoder.onnx",
            file("$tinyAvaModelDir/g2p_encoder.onnx"),
            minimumBytes = 1_000_000L
        )
        download(
            "https://raw.githubusercontent.com/mallahyari/tiny-ava/$upstreamCommit/demo/assets/g2p/g2p_decoder.onnx",
            file("$tinyAvaModelDir/g2p_decoder.onnx"),
            minimumBytes = 1_000_000L
        )
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareTinyAvaModels)
}


// TinyASR Persian speech recognition: model packs are downloaded from the pinned
// upstream model revision and kept compressed in the APK. The Rust engine is built
// for each Android ABI and runs fully on-device after installation.
val tinyAsrAssetsDir = file("src/main/assets/models")
val prepareTinyAsrModels = tasks.register("prepareTinyAsrModels") {
    val asr = file("$tinyAsrAssetsDir/tinyasr-fa.tzf.gz")
    val vad = file("$tinyAsrAssetsDir/tinyasr-silero-vad.onnx.gz")
    outputs.files(asr, vad)
    doLast {
        fun download(url: String, target: File, minimumBytes: Long) {
            if (target.isFile && target.length() >= minimumBytes) return
            target.parentFile.mkdirs()
            val partial = File(target.parentFile, target.name + ".part")
            partial.delete()
            URL(url).openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 240_000
                setRequestProperty("User-Agent", "Zurvan-TinyASR-Build")
            }.getInputStream().use { input ->
                partial.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            check(partial.isFile && partial.length() >= minimumBytes) {
                "TinyASR model download is incomplete: " + target.name
            }
            check(partial.renameTo(target)) { "Could not install TinyASR asset: " + target.name }
        }
        val modelRevision = "444b8ff"
        download(
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/" + modelRevision + "/models/fa.tzf.gz",
            asr, 25_000_000L
        )
        download(
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/" + modelRevision + "/models/silero_vad.onnx.gz",
            vad, 1_000_000L
        )
    }
}

val tinyAsrNativeOutput = layout.buildDirectory.dir("generated/tinyasr/jniLibs")
val buildTinyAsrNative = tasks.register<Exec>("buildTinyAsrNative") {
    workingDir = file("../native/tinyasr-jni")
    outputs.dir(tinyAsrNativeOutput)
    doFirst {
        tinyAsrNativeOutput.get().asFile.mkdirs()
        commandLine(
            "cargo", "ndk",
            "-t", "arm64-v8a",
            "-t", "armeabi-v7a",
            "-t", "x86_64",
            "-t", "x86",
            "-o", tinyAsrNativeOutput.get().asFile.absolutePath,
            "build", "--release"
        )
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareTinyAvaModels, prepareTinyAsrModels, buildTinyAsrNative)
}
