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
        versionCode = 10
        versionName = "2.3.1"
    }

    val envKeystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    val envKeystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val envKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
    val envKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    val hasPersistentKey = !envKeystorePath.isNullOrBlank()
        && !envKeystorePassword.isNullOrBlank()
        && !envKeyAlias.isNullOrBlank()
        && !envKeyPassword.isNullOrBlank()
        && file(envKeystorePath).exists()

    signingConfigs {
        if (hasPersistentKey) {
            create("persistent") {
                storeFile = file(envKeystorePath!!)
                storePassword = envKeystorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasPersistentKey) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasPersistentKey) {
                signingConfig = signingConfigs.getByName("persistent")
            }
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
