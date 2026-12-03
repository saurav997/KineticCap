plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.kineticcap.mocap"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.kineticcap.mocap"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        getByName("debug") {
            storeFile = layout.buildDirectory.file("generated-keystore/debug.keystore").get().asFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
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
        buildConfig = true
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

dependencies {
    val cameraxVersion = "1.5.3"

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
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
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    // Jetpack CameraX + Camera2Interop for low-latency pose analysis & lens intrinsic readout
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    implementation("androidx.startup:startup-runtime:1.1.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("androidx.work:work-runtime-ktx:2.10.1")

    implementation(platform("com.google.firebase:firebase-bom:33.13.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-storage")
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
    testImplementation("org.hamcrest:hamcrest-core:1.3")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("androidx.room:room-testing:2.7.2")
    testImplementation("androidx.sqlite:sqlite-bundled:2.5.2")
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
    val keystoreFile = layout.buildDirectory.file("generated-keystore/debug.keystore").get().asFile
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

fun compareSemVer(a: String, b: String): Int {
    val pa = a.split('.', '-')
    val pb = b.split('.', '-')
    val len = maxOf(pa.size, pb.size)
    for (i in 0 until len) {
        val sa = pa.getOrElse(i) { "0" }
        val sb = pb.getOrElse(i) { "0" }
        val ia = sa.toIntOrNull()
        val ib = sb.toIntOrNull()
        val cmp = if (ia != null && ib != null) ia.compareTo(ib) else sa.compareTo(sb)
        if (cmp != 0) return cmp
    }
    return 0
}

val localM2Root = rootProject.file(".gradle_home/local-m2")
if (gradle.startParameter.isOffline && localM2Root.exists()) {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            val gPath = requested.group.replace('.', '/')
            val artDir = File(localM2Root, "$gPath/${requested.name}")
            val reqVer = requested.version
            if (artDir.isDirectory && (reqVer == null || !File(artDir, reqVer).isDirectory)) {
                val best = artDir.listFiles { f -> f.isDirectory }
                    ?.map { it.name }
                    ?.sortedWith(::compareSemVer)
                    ?.lastOrNull()
                if (best != null) {
                    useVersion(best)
                }
            }
        }
    }
}

if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}
