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
        versionCode = 1
        versionName = "1.0.0"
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
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // Needed by MainActivity to communicate with LSPosed/Vector
    implementation("io.github.libxposed:service:101.0.0")

    // Xposed API used by the module
    compileOnly("io.github.libxposed:api:101.0.0")

    compileOnly("androidx.annotation:annotation:1.9.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
