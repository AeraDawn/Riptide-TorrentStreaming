pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // libtorrent4j built with Riptide's block requests (github.com/AeraDawn/Libtorrent4j-block-request).
        // Read from a fixed commit of its `maven` branch, not the branch itself: a commit can't
        // change afterwards, so what ships is exactly what was reviewed. After publishing a new
        // version there, put the branch's new commit here (and in the other settings file).
        maven("https://raw.githubusercontent.com/AeraDawn/Libtorrent4j-block-request/cac509c2966c04295fa0a4c4aabbcbb2727bbe9b") {
            content { includeVersionByRegex("org\\.libtorrent4j", ".*", ".*-riptide\\..*") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "TorrentStream"
include(":app")
