plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.anc.airgesture"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.anc.airgesture"
        minSdk = 29
        targetSdk = 34
        versionCode = 8
        versionName = "1.4.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 个人自用：release 直接用 debug 签名，省掉配置 keystore 的步骤
            signingConfig = signingConfigs.getByName("debug")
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