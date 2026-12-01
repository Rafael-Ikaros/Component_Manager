import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

val releaseKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
val releaseKeystorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
val releaseVersionName = providers.gradleProperty("componentVersionName").orNull
val releaseVersionCode = providers.gradleProperty("componentVersionCode").orNull?.toIntOrNull()
val devRelease = releaseVersionCode != null &&
    releaseVersionName?.matches(Regex("""[0-9]+\.[0-9]+\.[0-9]+-dev\.[1-9][0-9]*""")) == true
val supvanTestPackage = providers.gradleProperty("supvanTestPackage").orNull == "true"
val targetAbis = providers.gradleProperty("targetAbis").orNull?.split(',')?.map(String::trim)
    ?.also { values -> require(values.isNotEmpty() && values.all { it in setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }) { "Unsupported targetAbis" } }
val splitApks = providers.gradleProperty("splitApks").orNull == "true"
require(!splitApks || targetAbis == null) { "Use splitApks or targetAbis, not both" }
val hprtCpclSdkDir = providers.gradleProperty("hprtCpclSdkDir").orNull?.let(::file)
val hprtCpclJars = hprtCpclSdkDir?.let { sdkDir ->
    listOf("CPCL_SDK_V1.22.05.jar", "lzo_V1.0.jar").map { sdkDir.resolve(it) }.also { jars ->
        require(jars.all { it.isFile }) { "hprtCpclSdkDir must point to the official Android CPCL SDK app/libs directory" }
    }
}
val hasReleaseSigning = listOf(
    releaseKeystorePath,
    releaseKeystorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }

android {
    namespace = "com.componentvault.android"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        // Keep the install identity compatible with upstream releases.
        applicationId = "com.componentvault.android"
        manifestPlaceholders["launcherLabel"] = "@string/app_name"
        buildConfigField("boolean", "SUPVAN_T50_PRO", "false")
        minSdk = 28
        targetAbis?.let { ndk { abiFilters.addAll(it) } }
        targetSdk = 35
        versionCode = 35
        versionName = "0.8.0"
        if (releaseVersionCode != null && releaseVersionName != null) {
            versionCode = releaseVersionCode
            versionName = releaseVersionName
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(requireNotNull(releaseKeystorePath))
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (supvanTestPackage) {
                applicationIdSuffix = ".supvantest"
                versionNameSuffix = "-supvan-test"
                manifestPlaceholders["launcherLabel"] = "元件仓库 · T50 Pro 测试"
                buildConfigField("boolean", "SUPVAN_T50_PRO", "true")
            }
        }
        release {
            buildConfigField("boolean", "SUPVAN_T50_PRO", devRelease.toString())
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    splits {
        abi {
            isEnable = splitApks
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    sourceSets.getByName("main").apply {
        java.srcDir(if (hprtCpclSdkDir == null) "src/noHprtSdk/java" else "src/hprtSdk/java")
        hprtCpclSdkDir?.let { jniLibs.srcDir(it) }
    }

    packaging {
        if (hprtCpclSdkDir != null) {
            jniLibs.excludes += setOf("**/armeabi/**", "**/mips/**", "**/mips64/**")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        disable += "NullSafeMutableLiveData"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric fetches android-all-instrumented at test runtime. Maven Central's
            // repo1 endpoint can return HTTP 429 in CI, so use Google's Maven Central mirror.
            it.systemProperty(
                "robolectric.dependency.repo.url",
                "https://maven-central.storage-download.googleapis.com/maven2/",
            )
            it.systemProperty("robolectric.dependency.repo.id", "google-maven-central-mirror")
            it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(files("libs/LPAPI-2026-10-21-R.jar"))
    // The official LPAPI SDK uses Fastjson for its log metadata. R8 exposes
    // this previously unresolved runtime dependency; retain its real classes.
    implementation("com.alibaba:fastjson:1.2.83")
    hprtCpclJars?.let { implementation(files(it)) }
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation(composeBom)
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("net.sourceforge.jexcelapi:jxl:2.6.12")
    implementation("org.tukaani:xz:1.12")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-adaptive-navigation-suite")
    implementation("androidx.compose.material3.adaptive:adaptive:1.2.0")
    implementation("androidx.compose.material3.adaptive:adaptive-layout:1.2.0")
    implementation("androidx.compose.material3.adaptive:adaptive-navigation:1.2.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")

    testImplementation(kotlin("test"))
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.compose.ui:ui-test-junit4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
