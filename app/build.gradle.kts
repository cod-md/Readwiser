plugins {
    id("com.android.application")
}

android {
    namespace = "com.codmd.readwiser"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.codmd.readwiser"
        minSdk = 31
        targetSdk = 36
        versionCode = 5
        versionName = "2.1.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        checkReleaseBuilds = false
    }

    dependenciesInfo {
        includeInApk = false
    }
}

dependencies {
    // Xposed API used by the module (compileOnly; provided by Vector/LSPosed at runtime)
    compileOnly("io.github.libxposed:api:101.0.0")
    compileOnly("androidx.annotation:annotation:1.9.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
