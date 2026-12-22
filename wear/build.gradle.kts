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
      res.directories.add("../shared/res")
      kotlin.directories.clear()
      kotlin.directories.add("src")
      kotlin.directories.add("../shared/src")
      java.directories.clear()
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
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
  implementation(platform(libs.compose.bom))
  implementation(libs.activity.compose)
  implementation(libs.compose.material.icons.core)
  implementation(libs.compose.material3)
  implementation(libs.compose.ui)
  implementation(libs.compose.ui.tooling.preview)
  debugImplementation(libs.compose.ui.tooling)
  implementation(libs.core.ktx)
  implementation(libs.compose.remote.foundation)
  implementation(libs.compose.remote.creation.compose)
  implementation(libs.compose.remote.player.compose)
  implementation(libs.compose.remote.player.core)
  implementation(libs.glance.wear)
  implementation(libs.glance.wear.core)
  implementation(libs.lifecycle.runtime.compose)
  implementation(libs.wear.compose.foundation)
  implementation(libs.wear.compose.material3)
  implementation(libs.wear.compose.ui.tooling)
  implementation(libs.kotlinx.coroutines.android)
}
