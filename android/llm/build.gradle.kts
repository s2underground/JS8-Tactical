plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// On-device language model (llama.cpp, vendored at /vendor/llama.cpp) for the optional AI
// summary. Always built optimised: an unoptimised debug build is ~10x slower and would make
// every speed test meaningless.
android {
    namespace = "com.js8call.llm"
    compileSdk = 36
    // NDK r28 builds 16 KB-page-compatible libraries (and ships a 16 KB libc++_shared). A machine
    // that only has an older NDK can build with -Pjs8.ndkVersion=<version>.
    ndkVersion = (findProperty("js8.ndkVersion") as String?) ?: "28.2.13676358"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            // 64-bit ARM only: every phone or tablet able to run a model has it.
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                // No build path inside the libraries, so the same source builds the same bytes in
                // any folder (.github/workflows/reproducible.yml)
                cFlags += "-ffile-prefix-map=${rootDir.parentFile.absolutePath}=."
                cppFlags += "-ffile-prefix-map=${rootDir.parentFile.absolutePath}=."
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_PLATFORM=android-26",
                    "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384"
                )
                targets += listOf("js8llm")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // ILlmEngine / ITokenListener: the app talks to the isolated AI process over Binder.
    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
