plugins {
    id("com.android.library")
}

android {
    namespace = "dev.stz.usbaudio"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    // The NDK that CI already has, rather than downloading another one.
    System.getenv("ANDROID_NDK_LATEST_HOME")?.let { ndkVersion = File(it).name }

    defaultConfig {
        minSdk = 31
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += "arm64-v8a" }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("androidx.core:core-ktx:1.19.0")
}
