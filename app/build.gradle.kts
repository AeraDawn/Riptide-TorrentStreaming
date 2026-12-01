plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Set by GitHub Actions. Each build gets a higher versionCode so Android installs it as an update.
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
// Version from the build number: the last part counts 0–19, then the middle goes up; 20 of
// those and the first goes up (see VERSION).
fun riptideVersion(build: Int): String {
    // VERSION: "1.6.0 at build 120". Builds before that were 1.5.<build>.
    val m = Regex("""(\d+)\.(\d+)\.(\d+) at build (\d+)""").find(listOf(rootProject.file("../VERSION"), rootProject.file("VERSION")).firstOrNull { it.exists() }?.readText().orEmpty())
        ?: return "1.0.$build"
    val (ma, mi, pa, first) = m.destructured
    if (build < first.toInt()) return "1.5.$build"
    val total = (ma.toInt() * 20 + mi.toInt()) * 20 + pa.toInt() + (build - first.toInt())
    return "${total / 400}.${total / 20 % 20}.${total % 20}"
}
val appVersion = riptideVersion(buildNumber)
// For the release name in CI.
rootProject.file(".riptide-version").writeText(appVersion)
// Permanent signing key, decoded from the SIGNING_KEYSTORE_B64 repo secret by the workflow.
val keystorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { file(it).exists() }

android {
    // Code shared with the Windows app (desktop/ adds the same folder).
    sourceSets["main"].java.srcDir("../shared/src/main/kotlin")

    namespace = "io.github.aeradawn.riptide"
    compileSdk = 36

    defaultConfig {
        // The app's identity on devices (the code keeps its original package name).
        applicationId = "io.github.aeradawn.riptide"
        minSdk = 24
        targetSdk = 35
        versionCode = buildNumber
        versionName = appVersion

        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_PASSWORD")
                keyAlias = "torrentstream"
                keyPassword = System.getenv("SIGNING_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Shrinking keeps the APK small despite the large icon set; see proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (keystorePath != null) "release" else "debug")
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
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

val libtorrent4j = "2.1.0-39"
val media3 = "1.9.0"

dependencies {
    // Community torrent-site definitions (YAML) and the HTML they're read with.
    implementation("org.yaml:snakeyaml:2.3")
    implementation("org.jsoup:jsoup:1.18.3")
    // BitTorrent engine (libtorrent via JNI) + native libs per ABI
    implementation("org.libtorrent4j:libtorrent4j:$libtorrent4j")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:$libtorrent4j")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:$libtorrent4j")
    implementation("org.libtorrent4j:libtorrent4j-android-x86:$libtorrent4j")
    implementation("org.libtorrent4j:libtorrent4j-android-x86_64:$libtorrent4j")

    // Video player
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // FFmpeg audio decoders (E-AC3, AC3, DTS, TrueHD…) built by the Jellyfin project; version must match media3
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:$media3+1")

    // UI
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    // Google's Material Icons (Apache 2.0): the full icon set
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    // Poster / backdrop images
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    // Casting: Google Cast (Chromecast); AirPlay is implemented in-app
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
    // Google Drive app-folder sync (sign-in / authorization).
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    // Library database
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
