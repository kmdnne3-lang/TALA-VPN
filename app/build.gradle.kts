// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors

import com.android.build.gradle.internal.api.BaseVariantOutputImpl

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.tala.vpn.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tala.vpn"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Release signing comes ONLY from the environment (never from
            // the repository). Without the variables the APK stays unsigned
            // and must be signed locally before installation.
            val storeFilePath = System.getenv("TALA_SIGNING_STORE_FILE")
            signingConfig = if (!storeFilePath.isNullOrBlank()) {
                signingConfigs.create("release") {
                    storeFile = file(storeFilePath)
                    storePassword = System.getenv("TALA_SIGNING_STORE_PASSWORD")
                    keyAlias = System.getenv("TALA_SIGNING_KEY_ALIAS")
                    keyPassword = System.getenv("TALA_SIGNING_KEY_PASSWORD")
                }
            } else {
                null
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        jniLibs {
            // Engine cores (libaether.so, libxray.so, libhev-socks5-tunnel.so)
            // are executed from the extracted native dir; keep them unpacked.
            useLegacyPackaging = true
        }
    }

    // CI artifact naming: TALA-VPN-debug.apk / TALA-VPN-release.apk
    applicationVariants.all {
        outputs.all {
            (this as? BaseVariantOutputImpl)?.outputFileName = "TALA-VPN-$name.apk"
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.okhttp)
    implementation(project(":vpn-service"))
    implementation(project(":engine-manager"))
    implementation(project(":aether-engine"))
    implementation(project(":wayout-integration"))
    implementation(project(":xray-core"))
    implementation(project(":aimobix-integration"))
    implementation(project(":profile-manager"))
    implementation(project(":subscription-manager"))
    implementation(project(":network-monitor"))
    implementation(project(":security-manager"))
    implementation(project(":diagnostics"))
    implementation(project(":settings"))
    implementation(project(":update-manager"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // Per-app locales (Persian/English) via AppCompatDelegate.
    implementation("androidx.appcompat:appcompat:1.6.1")

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.datastore.preferences)

    // Room runtime only: the Room compiler runs in :profile-manager.
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)

    implementation(libs.zxing.android.embedded)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
}
