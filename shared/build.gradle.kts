plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.avaidyam.upnext.shared"
  compileSdk {
    version = release(37) {
      minorApiLevel = 2
    }
  }

  defaultConfig {
    minSdk = 36
  }

  sourceSets {
    getByName("main") {
      res.directories.clear()
      res.directories.add("res")
      kotlin.directories.clear()
      kotlin.directories.add("src")
      java.directories.clear()
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }
  buildFeatures { compose = true }
}

dependencies {
  api(platform(libs.compose.bom))
  api(libs.activity.compose)
  api(libs.compose.material.icons.core)
  api(libs.compose.material3)
  api(libs.compose.ui)
  api(libs.compose.ui.tooling.preview)
  api(libs.compose.remote.foundation)
  api(libs.compose.remote.creation.compose)
  api(libs.core.ktx)
  api(libs.lifecycle.runtime.compose)
  api(libs.kotlinx.coroutines.android)
  api(libs.kotlinx.serialization.json)
}
