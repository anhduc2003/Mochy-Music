@file:Suppress("UnstableApiUsage")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)

    repositories {
        google()
        mavenCentral()
        maven { setUrl("https://jitpack.io") }
        maven { setUrl("https://maven.aliyun.com/repository/public") }
    }
}

rootProject.name = "mochy"
includeBuild("modules/google-drive-backup")
include(":app")
include(":providers:lastfm")
include(":providers:shazamkit")

// byos module api, compiled .mochypck format, bridge, separate service packs, and kept built-in source modules
include(":modules:api")
include(":modules:pack")
include(":modules:bridge")
include(":modules:applemusic")
include(":modules:applemusic-pack")
include(":modules:spotify")
include(":modules:spotify-pack")
include(":modules:navidrome")
include(":modules:navidrome-pack")
include(":modules:monochrome")
include(":modules:jiosaavn")
include(":modules:soundcloud")

// the PC build: a separate module because :app is an Android application and nothing in its UI
// compiles off Android. It shares code with :app by copying the Android-free sources over.
include(":desktop")
