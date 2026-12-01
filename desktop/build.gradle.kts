import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.zip.ZipFile

plugins {
    kotlin("jvm") version "2.1.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
    id("org.jetbrains.compose") version "1.7.3"
}

group = "io.github.aeradawn.riptide"
// MSI versions must be MAJOR.MINOR.BUILD with BUILD <= 65535.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt().coerceIn(1, 65535)
fun riptideVersion(build: Int): String {
    // VERSION: "1.6.0 at build 120". Builds before that were 1.5.<build>.
    val m = Regex("""(\d+)\.(\d+)\.(\d+) at build (\d+)""").find(listOf(rootProject.file("../VERSION"), rootProject.file("VERSION")).firstOrNull { it.exists() }?.readText().orEmpty())
        ?: return "1.0.$build"
    val (ma, mi, pa, first) = m.destructured
    if (build < first.toInt()) return "1.5.$build"
    val total = (ma.toInt() * 20 + mi.toInt()) * 20 + pa.toInt() + (build - first.toInt())
    return "${total / 400}.${total / 20 % 20}.${total % 20}"
}
version = riptideVersion(buildNumber)
// For the release name in CI.
rootProject.file("../.riptide-version").writeText(version.toString())

kotlin {
    jvmToolchain(17)
    // Code shared with the Android app.
    sourceSets["main"].kotlin.srcDir("../shared/src/main/kotlin")
    // Tests for the shared code run here, on a plain JVM (CI runs them on every push).
    sourceSets["test"].kotlin.srcDir("../shared/src/test/kotlin")
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; showStandardStreams = System.getenv("SITE_CHECK") == "1" }
    environment("SITE_CHECK", System.getenv("SITE_CHECK") ?: "")
    environment("SITE_CHECK_ONLY", System.getenv("SITE_CHECK_ONLY") ?: "")
    environment("SITE_CHECK_EXTRA", System.getenv("SITE_CHECK_EXTRA") ?: "")
    environment("SITE_CHECK_DUMP", System.getenv("SITE_CHECK_DUMP") ?: "")
}

val libtorrent4j = "2.1.0-39"

dependencies {
    // Community torrent-site definitions (YAML) and the HTML they're read with.
    implementation("org.yaml:snakeyaml:2.3")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(compose.animation)

    // BitTorrent engine (libtorrent via JNI) + Windows native library
    implementation("org.libtorrent4j:libtorrent4j:$libtorrent4j")
    implementation("org.libtorrent4j:libtorrent4j-windows:$libtorrent4j")

    // Video: libVLC (bundled with the app) via vlcj
    implementation("uk.co.caprica:vlcj:4.7.3")

    // Artwork loading
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")

    // Finding Chromecasts / AirPlay devices on the network
    implementation("org.jmdns:jmdns:3.5.12")

    implementation("org.json:json:20240303")
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")

    testImplementation(kotlin("test"))
}

// Pull libtorrent's Windows DLL out of its jar so the app can load it from its install folder.
val extractNatives by tasks.registering {
    val out = layout.projectDirectory.dir("resources/windows")
    outputs.dir(out)
    doLast {
        val jar = configurations.runtimeClasspath.get().files.firstOrNull { it.name.startsWith("libtorrent4j-windows") }
            ?: error("libtorrent4j-windows jar not found")
        out.asFile.mkdirs()
        ZipFile(jar).use { zip ->
            val dlls = zip.entries().asSequence().filter { it.name.endsWith(".dll") }.toList()
            println("DLLs in ${jar.name}: ${dlls.map { it.name }}")
            dlls.forEach { e ->
                zip.getInputStream(e).use { input -> out.file("libtorrent4j.dll").asFile.outputStream().use { input.copyTo(it) } }
            }
        }
    }
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(extractNatives) }

compose.desktop {
    application {
        mainClass = "io.github.aeradawn.riptide.MainKt"
        jvmArgs += listOf(
            "-Xmx1g",
            "-Djava.library.path=\$APPDIR/resources",
            "-Dsun.java2d.d3d=false",
            "-Dfile.encoding=UTF-8",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Riptide"
            packageVersion = version.toString()
            description = "Stream torrents, with a library, casting and sync"
            vendor = "Riptide"
            includeAllModules = true
            appResourcesRootDir.set(layout.projectDirectory.dir("resources"))
            windows {
                iconFile.set(layout.projectDirectory.file("icons/icon.ico"))
                menu = true
                menuGroup = "Riptide"
                shortcut = true
                perUserInstall = true
                dirChooser = true
                upgradeUuid = "6f1e8c84-5d1b-4a0e-9b9f-2a7c3d1e5b42"
            }
        }
        buildTypes.release.proguard { isEnabled.set(false) }
    }
}
