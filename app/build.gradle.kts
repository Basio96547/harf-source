import java.util.Properties

plugins {
    id("com.android.application") version "8.13.0"
    id("org.jetbrains.kotlin.android") version "2.2.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
}

android {
    namespace = "app.harf.launcher"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.harf.launcher"
        minSdk = 35 // أندرويد 15 فما فوق، بقرار صاحب المشروع.
        targetSdk = 35
        versionCode = 23
        versionName = "3.4.2"
    }
    // مفتاح ثابت حتى تُثبَّت التحديثات فوق النسخة القديمة، ومكانه ملف محلي لا يُرفع. وبلا الملف يبقى مفتاح debug الذي يصنعه أندرويد.
    val key = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load) }
    if (!key.isEmpty) signingConfigs.getByName("debug") {
        storeFile = rootProject.file(key.getProperty("storeFile"))
        storePassword = key.getProperty("storePassword")
        keyAlias = key.getProperty("keyAlias")
        keyPassword = key.getProperty("keyPassword")
    }
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        signingConfig = signingConfigs.getByName("debug")
    }
    // يُقرأ من ملف التطبيق مباشرة. لو ضُغط أو فُك لأخذ مكانه في الجوال مرتين.
    androidResources.noCompress += "ear.onnx"
    buildFeatures.compose = true
    buildFeatures.aidl = true
    packaging.jniLibs {
        // المعالج يفتح مكتبته كملف مستقل، فتُفك المكتبات عند التثبيت.
        useLegacyPackaging = true
        // شبكة `habit.onnx` مجهّزة سلفًا لجيل v68 وحده.
        excludes += listOf("libQnnDsp*", "libQnnGpu*", "libQnnHtpPrepare*", "libQnnHtpV69*", "libQnnHtpV7*", "libQnnHtpV8*").map { "**/$it.so" }
    }
}

kotlin { jvmToolchain(21) }

dependencies {
    compileOnly(project(":hidden"))
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0")
    implementation("com.qualcomm.qti:qnn-runtime:2.47.0") // نسخة المكتبة التي جهّزت `habit.onnx`.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.google.code.gson:gson:2.11.0") // `org.json` في أندرويد لا يعمل خارج الجوال.
}
