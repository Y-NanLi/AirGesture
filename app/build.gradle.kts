plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 统一签名：本地和 CI 用同一个 debug keystore，保证版本之间能覆盖安装
val sharedKeystore = file("keystore/debug.keystore")

android {
    namespace = "com.anc.airgesture"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.anc.airgesture"
        minSdk = 29
        targetSdk = 34
        versionCode = 10
        versionName = "1.5.1"

        // 只打真机架构，去掉 x86/x86_64/armeabi-v7a，APK 体积和安装占用都小一半
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (sharedKeystore.exists()) {
            create("shared") {
                storeFile = sharedKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            if (sharedKeystore.exists()) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (sharedKeystore.exists()) {
                signingConfigs.getByName("shared")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // MediaPipe 的 .task 模型必须保持未压缩，否则 setModelAssetPath 读不到
    androidResources {
        noCompress += "task"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // Xposed 旧版 API：只在编译期可见，不打包进 APK
    compileOnly("de.robv.android.xposed:api:82")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-service:2.8.4")

    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")

    implementation("com.google.mediapipe:tasks-vision:0.10.14")
}
