/*
 * Lumen Launcher
 * Copyright (C) 2026 Jorge Mateu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlinx.kover")
    id("dev.detekt")
    id("org.jlleitschuh.gradle.ktlint")
}

android {
    namespace = "com.lumen.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lumen.launcher"
        minSdk = 26 // Android TV 8+
        targetSdk = 35
        versionCode = 4
        versionName = "0.2.2"
    }

    // One build per device kind (src/tcl, src/sony, src/stick, src/firetv): each keeps only its own code paths.
    flavorDimensions += "device"
    productFlavors {
        create("tcl") {
            dimension = "device"
            versionNameSuffix = "-tcl"
        }
        create("sony") {
            dimension = "device"
            versionNameSuffix = "-sony"
        }
        create("stick") {
            dimension = "device"
            versionNameSuffix = "-stick"
        } // Android TV sticks
        create("firetv") {
            dimension = "device"
            versionNameSuffix = "-firetv"
        } // Fire OS workarounds
    }

    // The release key: keystore.properties (not in git) names the keystore and its passwords.
    val keystoreProps = rootProject.file("keystore.properties")
    if (keystoreProps.exists()) {
        val p = Properties().apply { keystoreProps.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = rootProject.file(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            // Without keystore.properties (a fresh clone) the build still works, signed with the debug key.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        // Lets the pure-logic tests construct Android types such as Intent.
        unitTests.isReturnDefaultValues = true
        unitTests.all { it.useJUnitPlatform() } // Kotest runs on the JUnit 5 platform
    }
}

dependencies {
    implementation(project(":domain"))
    testImplementation("io.kotest:kotest-runner-junit5:6.3.0")
    testImplementation("io.kotest:kotest-assertions-core:6.3.0")
    constraints {
        // Lint's own classpath (not in the APK) bundles versions with open security advisories; raises the minimum.
        listOf(
            "org.bouncycastle:bcprov-jdk18on:1.87",
            "org.bouncycastle:bcpkix-jdk18on:1.87",
            "com.google.guava:guava:33.8.0-jre",
            "org.apache.commons:commons-lang3:3.22.0",
            "org.apache.httpcomponents:httpclient:4.5.14",
        ).forEach { add("androidLintTool", it) }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt.yml"))
    // What the code already had when detekt arrived (early returns, long key handlers): new code gets no such pass.
    baseline = file("detekt-baseline.xml")
}
