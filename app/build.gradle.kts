import java.io.ByteArrayOutputStream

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
    // Используем HEAD, так как origin/main может быть не обновлен локально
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

// Отдельный APK для сравнения нового движка; обычная сборка не меняет версию.
val defaultMedia3Version = libs.versions.media3.get()
val selectedMedia3Version = providers.gradleProperty("lunaMedia3Version").getOrElse(defaultMedia3Version)
val customDecoderDir = providers.gradleProperty("lunaDecoderDir").orNull
require(selectedMedia3Version in setOf(defaultMedia3Version, "1.11.1")) {
    "Unsupported experimental Media3 version: $selectedMedia3Version"
}
if (selectedMedia3Version != defaultMedia3Version) {
    require(customDecoderDir != null) { "Experimental Media3 requires matching rebuilt decoder AARs" }
}
if (customDecoderDir != null) {
    val provenance = rootProject.file(customDecoderDir).resolve("sources.txt")
    val expectedCommit = when (selectedMedia3Version) {
        "1.9.0" -> "7cc1056f840ce226598d3b990d4a6f7cd17e2831"
        "1.11.1" -> "8c6678b657ede1e7883fc164ef73ed483c7796c3"
        else -> error("Unknown Media3 source revision")
    }
    require(provenance.isFile && provenance.readLines().contains("media3=$expectedCommit")) {
        "Decoder sources.txt must match Media3 $selectedMedia3Version"
    }
}
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.media3") useVersion(selectedMedia3Version)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.leanback)
    implementation(libs.androidx.appcompat)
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
    val decoderNames = listOf("lib-decoder-ffmpeg-release.aar", "lib-decoder-av1-release.aar")
    val decoderDir = providers.gradleProperty("lunaDecoderDir")
        .map { rootProject.file(it) }.getOrElse(file("libs"))
    val decoderFiles = decoderNames.map { decoderDir.resolve(it) }
    require(decoderFiles.all { it.isFile }) { "Missing decoder AAR(s) in $decoderDir" }
    implementation(files(decoderFiles))
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"), "exclude" to decoderNames)))

    // Room Database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.ui.graphics)
    ksp(libs.androidx.room.compiler)

    // Для загрузки изображений
    implementation(libs.coil)

    // LeakCanary 2.14 несовместим с Lifecycle в экспериментальном Media3 1.11.1.
    // Диагностика утечек только по явному запросу разработчика, вне обычных APK.
    val enableLeakCanary = providers.gradleProperty("lunaLeakCanary").orNull == "true"
    if (enableLeakCanary) {
        require(selectedMedia3Version == defaultMedia3Version) {
            "LeakCanary 2.14 is not compatible with experimental Media3"
        }
        debugImplementation(libs.leakcanary.android)
    }

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
