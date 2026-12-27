plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

android {
  namespace = "com.avaidyam.upnext"
  compileSdk {
    version = release(37) {
      minorApiLevel = 2
    }
  }

  defaultConfig {
    applicationId = "com.avaidyam.upnext"
    minSdk = 36
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"
    ndk {
      abiFilters += listOf("arm64-v8a", "armeabi-v7a")
    }
  }
  androidResources {
    localeFilters += "en"
  }

  sourceSets {
    getByName("main") {
      manifest.srcFile("AndroidManifest.xml")
      res.directories.clear()
      res.directories.add("res")
      kotlin.directories.clear()
      kotlin.directories.add("src")
      java.directories.clear()
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      signingConfig = signingConfigs.getByName("debug")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }
  buildFeatures { compose = true }
  packaging {
    dex {
      useLegacyPackaging = true
    }
  }
  dependenciesInfo {
    includeInApk = false
  }
}

dependencies {
  implementation(project(":shared"))
  implementation(libs.compose.remote.player.compose)
  implementation(libs.compose.remote.player.core)
  implementation(libs.glance.wear)
  implementation(libs.glance.wear.core)
  implementation(libs.wear.compose.foundation)
  implementation(libs.wear.compose.material3)
  debugImplementation(libs.compose.ui.tooling)
}
