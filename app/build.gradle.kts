plugins { id("com.android.application") }

android {
    namespace = "com.trydent.launchertweaks"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "com.trydent.launchertweaks"
        minSdk = 34
        targetSdk = 36
        versionCode = 7
        versionName = "1.6"
        ndk { abiFilters += "arm64-v8a" }
    }
    sourceSets {
        getByName("main") {
            manifest.srcFile("AndroidManifest.xml")
            java.setSrcDirs(listOf("src"))
            res.setSrcDirs(listOf("res"))
            resources.setSrcDirs(listOf("meta"))
        }
        getByName("debug") {
            manifest.srcFile("debug/AndroidManifest.xml")
            java.setSrcDirs(listOf("debug/src"))
        }
    }
    signingConfigs {
        create("module") {
            storeFile = file(System.getenv("KEYSTORE") ?: "${System.getProperty("user.home")}/.android/freeformunlock.jks")
            storePassword = "android"; keyAlias = "key"; keyPassword = "android"
        }
    }
    buildTypes {
        // A second app beside the real one, to try the text view without the launcher.
        debug { applicationIdSuffix = ".test"; signingConfig = signingConfigs.getByName("module") }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("module")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    lint { checkReleaseBuilds = false }
}

dependencies {
    compileOnly(project(":xposed"))
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
