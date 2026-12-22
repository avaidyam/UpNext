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
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures { compose = true }
}

dependencies {
  api(platform(libs.compose.bom))
  api(libs.compose.material3)
  api(libs.compose.ui)
  api(libs.compose.remote.foundation)
  api(libs.compose.remote.creation.compose)
  api(libs.core.ktx)
  api(libs.kotlinx.serialization.json)
}
