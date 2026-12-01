plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// js8core uses header-only Eigen. Point CMake at the copy vendored in this
// repository instead of letting the NDK find-path pick up a host copy.
val eigenIncludeDir = rootProject.projectDir.parentFile.resolve("vendor")

android {
    namespace = "com.js8call.core"
    compileSdk = 36
    // NDK r28 builds 16 KB-page-compatible libraries (and ships a 16 KB libc++_shared). A machine
    // that only has an older NDK can build with -Pjs8.ndkVersion=<version>.
    ndkVersion = (findProperty("js8.ndkVersion") as String?) ?: "28.2.13676358"

    defaultConfig {
        minSdk = 26 // Android 8.0 (required for Oboe)

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")

        // Native build configuration
        externalNativeBuild {
            cmake {
                // No build path inside the libraries, so the same source builds the same bytes in
                // any folder (.github/workflows/reproducible.yml)
                cFlags += "-ffile-prefix-map=${rootDir.parentFile.absolutePath}=."
                cppFlags += "-ffile-prefix-map=${rootDir.parentFile.absolutePath}=."
                targets += listOf("js8core", "js8core-android", "js8core-jni")
                cppFlags += listOf(
                    "-std=c++20",
                    "-fexceptions",
                    "-frtti",
                    "-Wall",
                    "-Wextra"
                )
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_PLATFORM=android-26",
                    "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384",
                    "-DEIGEN3_INCLUDE_DIR=${eigenIncludeDir.absolutePath}"
                )
            }
        }

        // 64-bit plus 32-bit ARM: some Fire OS devices (e.g. Fire HD 10 2019)
        // run a 32-bit userland and only accept armeabi-v7a
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            // Enable native optimizations
            externalNativeBuild {
                cmake {
                    cppFlags += "-O3"
                    arguments += "-DCMAKE_BUILD_TYPE=Release"
                }
            }
        }
        debug {
            externalNativeBuild {
                cmake {
                    cppFlags += listOf("-g", "-O0")
                    arguments += "-DCMAKE_BUILD_TYPE=Debug"
                }
            }
        }
    }

    // CMake configuration
    externalNativeBuild {
        cmake {
            path = file("../CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Enable prefab for Oboe
    buildFeatures {
        prefab = true
        prefabPublishing = true
    }

    // Prefab configuration (exports our library)
    prefab {
        create("js8core") {
            headers = file("../../core/include").absolutePath
        }
        create("js8core-android") {
            headers = file("../../adapters/android/include").absolutePath
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Package native libraries
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    // Source sets
    sourceSets {
        getByName("main") {
            // Kotlin sources from JNI directory
            java.srcDirs(
                "../../adapters/android/jni/kotlin",
                "../../adapters/android/jni/java"
            )
        }
        getByName("androidTest") {
            // The desktop project's reference recordings, packaged into the
            // test APK rather than copied into the tree.
            assets.srcDirs("../../media/tests")
        }
    }
}

dependencies {
    // Oboe for audio
    implementation("com.google.oboe:oboe:1.11.2") // 1.11.2: prebuilt library is 16 KB aligned

    // AndroidX core
    implementation("androidx.core:core-ktx:1.12.0")

    // USB serial bridge (Hamlib Android adapter)
    implementation("com.github.mik3y:usb-serial-for-android:3.7.3")

    // Testing
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
