import java.io.ByteArrayOutputStream
import java.security.MessageDigest

// Функция для безопасного выполнения команд через Providers API (совместимо с Gradle 8+)
fun getGitOutput(vararg command: String): String {
    return try {
        providers.exec {
            commandLine(*command)
            isIgnoreExitValue = true // Не ломать сборку, если git вернет ошибку (например, нет тегов)
        }.standardOutput.asText.get().trim()
    } catch (e: Exception) {
        ""
    }
}

val gitVersionCode: Int by lazy {
    // Используем HEAD, так как удалённая ветка master может быть не обновлена локально
    val output = getGitOutput("git", "rev-list", "--count", "HEAD")
    output.toIntOrNull() ?: 1
}

val gitVersionName: String by lazy {
    val output = getGitOutput("git", "describe", "--tags", "--dirty")

    // Если тегов нет (ошибка fatal или пусто), берем короткий хеш коммита
    if (output.isEmpty() || output.contains("fatal") || output.contains("не найдены")) {
        val commitHash = getGitOutput("git", "rev-parse", "--short", "HEAD")
        // Возвращаем временную версию, пока вы не создадите тег
        if (commitHash.isNotEmpty()) "0.0.1-dev-$commitHash" else "0.0.1"
    } else {
        output.replaceFirst("^v".toRegex(), "")
    }
}

// Ключ подписи релиза из переменных окружения (CI, см. .github/workflows/release.yml).
// Путь KEYSTORE_FILE - относительно модуля app (например, keystore/release.jks).
// Без переменных релиз собирается неподписанным, как раньше.
fun envOrNull(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

val releaseKeystorePath: String? = envOrNull("KEYSTORE_FILE")

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.lunaplayer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.justplus.player.luna"
        minSdk = 23
        targetSdk = 34
        versionCode = gitVersionCode
        versionName = gitVersionName
        // Выводим в консоль при сборке
        println("Building Version: $versionName ($versionCode)")

        vectorDrawables.useSupportLibrary = true
    }

    buildFeatures {
        buildConfig = true
        viewBinding = false
    }

    signingConfigs {
        releaseKeystorePath?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = envOrNull("KEYSTORE_PASSWORD")
                keyAlias = envOrNull("RELEASE_SIGN_KEY_ALIAS")
                keyPassword = envOrNull("RELEASE_SIGN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (releaseKeystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Release-like, non-debuggable build for on-device performance measurements.
        // Signed with the debug key, not with the production release key.
        create("performance") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    testOptions {
        unitTests {
            // Robolectric: Android API (Uri, SharedPreferences, org.json) в JVM тестах
            isIncludeAndroidResources = true
        }
    }
    packaging {
        resources {
            // BouncyCastle (зависимость smbj) - multi-release jar с манифестами OSGi
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
    lint {
        disable.add("MissingTranslation")
        disable.add("UnsafeOptInUsageError")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
    }
}

// Временно поддерживаем сборку нового комплекта до атомарной замены AAR и версии.
val defaultMedia3Version = libs.versions.media3.get()
val selectedMedia3Version = providers.gradleProperty("lunaMedia3Version").getOrElse(defaultMedia3Version)
val customDecoderDir = providers.gradleProperty("lunaDecoderDir").orNull
require(selectedMedia3Version in setOf(defaultMedia3Version, "1.11.1")) {
    "Unsupported experimental Media3 version: $selectedMedia3Version"
}
if (selectedMedia3Version != defaultMedia3Version) {
    require(customDecoderDir != null) { "Experimental Media3 requires matching rebuilt decoder AARs" }
}
val decoderNames = listOf("lib-decoder-ffmpeg-release.aar", "lib-decoder-av1-release.aar")
val decoderDir = customDecoderDir?.let { rootProject.file(it) } ?: file("libs")
// С новой версией проверяем и локальные AAR: старые бинарники не пройдут.
if (customDecoderDir != null || selectedMedia3Version == "1.11.1") {
    val provenance = decoderDir.resolve("sources.txt")
    val expectedCommit = when (selectedMedia3Version) {
        "1.9.0" -> "7cc1056f840ce226598d3b990d4a6f7cd17e2831"
        "1.11.1" -> "8c6678b657ede1e7883fc164ef73ed483c7796c3"
        else -> error("Unknown Media3 source revision")
    }
    val expectedNdk = when (selectedMedia3Version) {
        "1.9.0" -> "27.0.12077973"
        "1.11.1" -> "28.2.13676358"
        else -> error("Unknown Media3 toolchain")
    }
    // Проверяем весь манифест, как при замене AAR в CI, а не только ревизию Media3.
    // Сортировка допускает иной порядок строк, но не лишние или повторяющиеся ключи.
    val expectedSources = listOf(
        "media3=$expectedCommit",
        "media3_version=$selectedMedia3Version",
        "ffmpeg=c41ff724ede7da657762d61097e26fac296c53bf",
        "dav1d=42b2b24fb8819f1ed3643aa9cf2a62f03868e3aa",
        "cpu_features=d3b2440fcfc25fe8e6d0d4a85f06d68e98312f5b",
        "ndk=$expectedNdk",
        "codecs=vorbis opus flac alac pcm_mulaw pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca mlp truehd"
    )
    require(provenance.isFile && provenance.readLines().sorted() == expectedSources.sorted()) {
        "Decoder sources.txt must match the pinned Media3 $selectedMedia3Version build configuration"
    }
    val checksums = decoderDir.resolve("SHA256SUMS")
    require(checksums.isFile) { "Missing decoder checksums" }
    for (name in decoderNames) {
        val aar = decoderDir.resolve(name)
        require(aar.isFile) { "Missing decoder AAR: $name" }
        val digest = MessageDigest.getInstance("SHA-256")
        aar.inputStream().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        require(checksums.readLines().any { it == "$hash  ./$name" || it == "$hash  $name" }) {
            "Decoder checksum mismatch: $name"
        }
    }
}
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.media3") useVersion(selectedMedia3Version)
    }
}

// Keep the same local AAR selection, but avoid the nested map expression that
// Android Lint's GradleDetector can misinterpret as a Maven coordinate on Windows.
val bundledAars = fileTree("libs") {
    include("*.aar")
    exclude(decoderNames)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.leanback)
    implementation(libs.androidx.appcompat)
    implementation("androidx.asynclayoutinflater:asynclayoutinflater:1.1.0")
    implementation("androidx.asynclayoutinflater:asynclayoutinflater-appcompat:1.1.0")
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.okhttp)
    implementation(libs.smbj)

    // Media3 dependencies
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    implementation(libs.media3.decoder)
    implementation(libs.media3.common)
    implementation(libs.media3.container)
    implementation(libs.media3.extractor)
    // Media3 Extensions (HLS, DASH, RTSP)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.smoothstreaming)
    implementation(libs.media3.exoplayer.rtsp)
    // Сборка из проверенных исходников может подменить только декодеры FFmpeg/dav1d.
    // Остальные AAR (в частности libdovi с собственным JNI) остаются неизменными.
    val decoderFiles = decoderNames.map { decoderDir.resolve(it) }
    require(decoderFiles.all { it.isFile }) { "Missing decoder AAR(s) in $decoderDir" }
    implementation(files(decoderFiles))
    implementation(bundledAars)

    // Room Database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.ui.graphics)
    ksp(libs.androidx.room.compiler)

    // Для загрузки изображений
    implementation(libs.coil)

    // LeakCanary 2.14 несовместим с Lifecycle в Media3 1.11.1.
    // Не подключаем его и после перехода новой версии в основную сборку.
    val enableLeakCanary = providers.gradleProperty("lunaLeakCanary").orNull == "true"
    if (enableLeakCanary) {
        require(selectedMedia3Version == "1.9.0") {
            "LeakCanary 2.14 is not compatible with Media3 $selectedMedia3Version"
        }
        debugImplementation(libs.leakcanary.android)
    }

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
