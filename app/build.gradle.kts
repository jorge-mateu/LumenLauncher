import java.util.Properties

plugins {
    id("com.android.application")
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
        create("tcl") { dimension = "device"; versionNameSuffix = "-tcl" }
        create("sony") { dimension = "device"; versionNameSuffix = "-sony" }
        create("stick") { dimension = "device"; versionNameSuffix = "-stick" } // Android TV sticks
        create("firetv") { dimension = "device"; versionNameSuffix = "-firetv" } // Fire OS workarounds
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
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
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
