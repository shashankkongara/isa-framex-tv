plugins {
    id("com.android.application")
}

android {
    namespace = "com.isa.framextv"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.isa.framextv"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // The helper process finds its classes by name in this APK, so nothing may be renamed or left out.
            isMinifyEnabled = false
            // Signed with this Mac's own debug key: enough for installing it by hand, and the same key
            // has to sign every later version, or Android refuses to update the app.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // The tests do not depend on each other, so they run in several processes at once.
        unitTests.all { it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 3).coerceIn(1, 5) }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
