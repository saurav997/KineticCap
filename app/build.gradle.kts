plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val debugKeystoreFile: File = rootProject.file(".signing/debug.keystore")

android {
    namespace = "com.kineticcap.mocap"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.kineticcap.mocap"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Phones and tablets only. Debug adds x86_64 below for emulators.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        getByName("debug") {
            // Outside build/: `gradlew clean` must not change the signing key (that breaks reinstalling
            // over an existing install and invalidates the SHA-1 registered for Google sign-in).
            storeFile = debugKeystoreFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            ndk {
                abiFilters += "x86_64"
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        noCompress += listOf("onnx", "task", "tflite")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    // Room writes each schema version here, so every future migration can be tested against it.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val cameraxVersion = "1.5.3"

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3:1.5.0-rc01")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

    // Jetpack CameraX + Camera2Interop for low-latency pose analysis & lens intrinsic readout
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("androidx.work:work-runtime-ktx:2.10.1")

    implementation(platform("com.google.firebase:firebase-bom:33.13.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // On-device MediaPipe Pose Landmarker (33 metric 3D world + normalized landmarks, GPU/CPU delegate, 16 KB ELF aligned)
    implementation("com.google.mediapipe:tasks-vision:0.10.35")

    // On-device ONNX Runtime 1.32 pose & marker-enhancer runtime (RTMPose / ViTPose + NNAPI / XNNPACK)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    // On-device QR pairing generation & decoding (no network dependency)
    implementation("com.google.zxing:core:3.5.3")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")

    androidTestImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("junit:junit:4.13.2")
}

val ensureLocalDebugKeystore = tasks.register<Exec>("ensureLocalDebugKeystore") {
    val keystoreFile = debugKeystoreFile
    onlyIf { !keystoreFile.exists() }
    doFirst {
        keystoreFile.parentFile.mkdirs()
    }
    val javaHome = System.getProperty("java.home")
    val keytoolExe = File(javaHome, "bin/keytool.exe").takeIf { it.exists() }?.absolutePath
        ?: File(javaHome, "bin/keytool").absolutePath
    commandLine(
        keytoolExe,
        "-genkeypair",
        "-v",
        "-keystore", keystoreFile.absolutePath,
        "-storepass", "android",
        "-alias", "androiddebugkey",
        "-keypass", "android",
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-validity", "10000",
        "-dname", "CN=Android Debug,O=Android,C=US"
    )
}

tasks.matching { it.name.contains("SigningDebug") || it.name == "packageDebug" }.configureEach {
    dependsOn(ensureLocalDebugKeystore)
}

if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}
