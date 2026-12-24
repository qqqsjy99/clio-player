import java.net.URI
import java.time.LocalDate
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}

fun signingValue(key: String, vararg envKeys: String): String? =
    providers.gradleProperty(key).orNull?.takeIf { it.isNotBlank() }
        ?: envKeys.firstNotNullOfOrNull { envKey ->
            System.getenv(envKey)?.takeIf { it.isNotBlank() }
        }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("releaseStoreFile", "KEYSTORE_FILE", "RELEASE_STORE_FILE")
val releaseStorePassword = signingValue("releaseStorePassword", "KEYSTORE_PASSWORD", "RELEASE_STORE_PASSWORD")
val releaseKeyAlias = signingValue("releaseKeyAlias", "KEY_ALIAS", "RELEASE_KEY_ALIAS")
val releaseKeyPassword = signingValue("releaseKeyPassword", "KEY_PASSWORD", "RELEASE_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() &&
    !releaseStorePassword.isNullOrEmpty() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrEmpty()
val buildDate = LocalDate.now().toString().replace('-', '.')

val versionProps = Properties().apply {
    val file = rootProject.file("version.properties")
    require(file.isFile) { "Missing ${file.path}; restore version.properties before building." }
    file.inputStream().use(::load)
}
val appVersionName = versionProps.getProperty("versionName")?.trim().orEmpty()
require(appVersionName.matches(Regex("""^\d+\.\d+\.\d+$"""))) {
    "version.properties versionName must be MAJOR.MINOR.PATCH"
}
val appVersionCode = versionProps.getProperty("versionCode")?.trim()?.toLongOrNull()
    ?: error("version.properties versionCode must be a positive integer")
require(appVersionCode > 0) {
    "version.properties versionCode must be a positive integer"
}

val clioGithubRepository = providers.gradleProperty("clioGithubRepository").orElse("").get().trim()
require(clioGithubRepository.isEmpty() || clioGithubRepository.matches(Regex("[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9_-][A-Za-z0-9_.-]*"))) {
    "clioGithubRepository must be in owner/repository format"
}
val buildingCraft = gradle.startParameter.taskNames.any { it.contains("craft", ignoreCase = true) }
val buildingCar = gradle.startParameter.taskNames.any { it.contains("Car") }
val craftRepositoryRequired =
    "Craft builds require -PclioGithubRepository=owner/repository; empty values silently remove feedback and update entries"
require(!buildingCraft || clioGithubRepository.isNotEmpty()) { craftRepositoryRequired }
val craftDebuggable = providers.gradleProperty("clioCraftDebuggable").orNull != "false"
val allowDebugSigning = providers.gradleProperty("clioAllowDebugSigning").orNull == "true"
val craftSigningRequired =
    "Craft release builds would be debug-signed because no release keystore is configured. " +
        "Provide release signing values, or pass -PclioAllowDebugSigning=true to intentionally ship a debug-signed build"
require(
    !buildingCraft || craftDebuggable || hasReleaseSigning || allowDebugSigning,
) { craftSigningRequired }
val carSigningRequired =
    "Car builds are non-debuggable and need release signing values, or -PclioAllowDebugSigning=true " +
        "to intentionally use the Android Debug certificate for local delivery"
require(!buildingCar || hasReleaseSigning || allowDebugSigning) { carSigningRequired }
val carSourceAssetsDir = providers.gradleProperty("clioCarSourceAssetsDir").orNull?.trim().orEmpty()
gradle.taskGraph.whenReady {
    val hasCraftTask = allTasks.any {
        it.project == project && it.name.contains("craft", ignoreCase = true)
    }
    require(!hasCraftTask || clioGithubRepository.isNotEmpty()) { craftRepositoryRequired }
    require(
        !hasCraftTask || craftDebuggable || hasReleaseSigning || allowDebugSigning,
    ) { craftSigningRequired }
    val hasCarTask = allTasks.any {
        it.project == project && it.name.contains("Car")
    }
    require(!hasCarTask || hasReleaseSigning || allowDebugSigning) { carSigningRequired }
}

val clioUpdateFeedUrl = providers.gradleProperty("clioUpdateFeedUrl")
    .orNull
    ?.trim()
    .orEmpty()
    .ifEmpty {
        if (clioGithubRepository.isNotEmpty()) {
            "https://github.com/$clioGithubRepository/releases/latest/download/update.json"
        } else {
            ""
        }
    }
if (clioUpdateFeedUrl.isNotEmpty()) {
    val feedUri = runCatching { URI(clioUpdateFeedUrl) }.getOrElse {
        error("clioUpdateFeedUrl must be a valid HTTPS URL")
    }
    require(
        feedUri.scheme.equals("https", ignoreCase = true) &&
            !feedUri.host.isNullOrBlank() &&
            feedUri.userInfo == null,
    ) {
        "clioUpdateFeedUrl must be an absolute HTTPS URL without embedded credentials"
    }
}

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "btm.m.auraplayer"
    compileSdk = 37
    localProps.getProperty("ndk.dir")?.takeIf { it.isNotBlank() }?.let { dir ->
        val srcProps = file("$dir/source.properties")
        if (srcProps.isFile) {
            val props = Properties().apply { srcProps.inputStream().use(::load) }
            props.getProperty("Pkg.Revision")?.takeIf { it.isNotBlank() }?.let { ndkVersion = it }
        }
    }
    ndkVersion = "30.0.16248370"
    defaultConfig {
        applicationId = "btm.m.auraplayer"
        manifestPlaceholders["appLabel"] = "Clio Player"
        resValue("string", "default_cloud_search_source", "netease")
        minSdk = 33
        targetSdk = 37
        versionCode = appVersionCode.toInt()
        versionName = "$appVersionName Clio"
        buildConfigField("String", "CLIO_GITHUB_REPOSITORY", buildConfigString(clioGithubRepository))
        buildConfigField("String", "CLIO_UPDATE_FEED_URL", buildConfigString(clioUpdateFeedUrl))
        buildConfigField("String", "BUILD_DATE", buildConfigString(buildDate))
        buildConfigField("boolean", "CLIO_CAR_EDITION", "false")
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += ""
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
    buildFeatures { compose = true; buildConfig = true; resValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-phone-features.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("craft") {
            initWith(getByName("debug"))
            isDebuggable = providers.gradleProperty("clioCraftDebuggable").orNull != "false"
            isMinifyEnabled = providers.gradleProperty("clioOptimizeCraft").orNull == "true"
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            if (isMinifyEnabled) {
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-phone-features.pro")
            }
            applicationIdSuffix = ".craft"
            versionNameSuffix = "-craft"
            manifestPlaceholders["appLabel"] = "Clio Player"
            resValue("string", "default_cloud_search_source", "all")
            matchingFallbacks += listOf("debug")
        }
        create("car") {
            initWith(getByName("release"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            applicationIdSuffix = ".car"
            versionNameSuffix = "-car"
            manifestPlaceholders["appLabel"] = "Clio 车机版"
            resValue("string", "default_cloud_search_source", "all")
            buildConfigField("boolean", "CLIO_CAR_EDITION", "true")
            // Car builds are delivered locally and must never offer phone GitHub releases as updates.
            buildConfigField("String", "CLIO_GITHUB_REPOSITORY", "\"\"")
            buildConfigField("String", "CLIO_UPDATE_FEED_URL", "\"\"")
            matchingFallbacks += listOf("release")
        }
    }
    sourceSets {
        // 手机版专属品牌图标与桌面图标资源，避免影响车机版 (car) 的既有图标资源。
        named("debug") {
            res.directories.add("src/phone/res")
        }
        named("release") {
            res.directories.add("src/phone/res")
        }
        named("craft") {
            res.directories.add("src/phone/res")
        }
        named("car") {
            if (carSourceAssetsDir.isNotEmpty()) {
                assets.directories.add(carSourceAssetsDir)
            }
        }
    }
    packaging {
        jniLibs {
            excludes += listOf(
                "**/libonnxruntime.so",
                "**/libonnxruntime4j_jni.so",
            )
        }
    }
}
androidComponents {
    onVariants { variant ->
        if (variant.buildType == "car") {
            // Car releases can advance independently of the phone build.
            variant.outputs.forEach { output ->
                output.versionCode.set(maxOf(appVersionCode.toInt(), 1010083))
                output.versionName.set(if (appVersionCode < 1010083L) "1.0.41 Clio-car" else "$appVersionName Clio-car")
            }
            // Car edition is delivered as a side-loaded, compact head-unit APK: deflate dex, keep
            // only zh/en resources and drop Japanese assets (stored in the phone-only asset source).
            variant.packaging.dex.useLegacyPackaging.set(true)
            variant.androidResources.localeFilters.addAll("zh", "en")
        } else {
            // Japanese UI copy/legal documents stay phone-only; car keeps zh + en only.
            variant.sources.assets?.addStaticSourceDirectory("src/phone/assets")
        }
    }
}
dependencies {
    implementation("io.github.proify.lyricon:provider:0.1.70")
    implementation(project(":provider-core"))
    implementation(project(":provider-http"))
    implementation(project(":folder-scan"))
    implementation(project(":cast-dlna"))
    implementation(project(":local-library"))
    implementation("com.github.Adonai:jaudiotagger:2.3.15")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("com.mocharealm.accompanist:lyrics-core:0.4.7")
    implementation("com.materialkolor:material-color-utilities:5.0.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.31.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-icons-android:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.4")
    implementation("io.github.kyant0:backdrop:2.0.0")
    implementation("io.github.kyant0:shapes:1.2.0")
    implementation("io.github.itoseo:coui:0.0.1-alpha9")
    implementation("org.jetbrains.compose.ui:ui:1.11.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.11.0")
    implementation("org.jetbrains.compose.animation:animation:1.11.0")
    implementation("androidx.activity:activity-compose:1.12.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-session:1.9.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.9.0")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
