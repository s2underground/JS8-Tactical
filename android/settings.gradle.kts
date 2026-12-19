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
        google()
        mavenCentral()
        // JitPack builds artifacts from any GitHub repository on request, so it serves exactly one
        // library here, usb-serial-for-android (com.github.mik3y), and that library comes only from
        // it: no other group can resolve from JitPack, and no other repository can answer for this one.
        exclusiveContent {
            forRepository { maven { url = uri("https://jitpack.io") } }
            filter { includeGroup("com.github.mik3y") }
        }
    }
}

rootProject.name = "JS8Call-Android"
include(":js8core-lib")
include(":llm")
include(":sdr")
include(":voacap")
include(":app")
