pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        // libtorrent4j built with Riptide's block requests (github.com/AeraDawn/Libtorrent4j-block-request).
        maven("https://raw.githubusercontent.com/AeraDawn/Libtorrent4j-block-request/maven") {
            content { includeVersionByRegex("org\\.libtorrent4j", ".*", ".*-riptide\\..*") }
        }
        mavenCentral()
        google()
    }
}
rootProject.name = "TorrentStreamDesktop"
