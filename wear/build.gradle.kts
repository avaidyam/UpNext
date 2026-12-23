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
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures { compose = true }
  packaging {
    dex {
      useLegacyPackaging = true
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

dependencies {
  implementation(project(":shared"))
  implementation(libs.activity.compose)
  implementation(libs.compose.material.icons.core)
  implementation(libs.compose.remote.player.compose)
  implementation(libs.compose.remote.player.core)
  implementation(libs.glance.wear)
  implementation(libs.glance.wear.core)
  implementation(libs.lifecycle.runtime.compose)
  implementation(libs.wear.compose.foundation)
  implementation(libs.wear.compose.material3)
  implementation(libs.kotlinx.coroutines.android)
  debugImplementation(libs.compose.ui.tooling)
  implementation(libs.compose.ui.tooling.preview)
}
