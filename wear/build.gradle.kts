plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.plugin.compose")
}

android {
  namespace = "com.example"
  compileSdk = 37

  defaultConfig {
    applicationId = "com.aistudio.dayblock.kxpqmr"
    minSdk = 37
    targetSdk = 37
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

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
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
  implementation(platform("androidx.compose:compose-bom:2024.09.00"))
  implementation("androidx.activity:activity-compose:1.10.1")
  implementation("androidx.compose.material:material-icons-core")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.ui:ui:1.11.0")
  implementation("androidx.core:core-ktx:1.18.0")
  implementation("androidx.compose.remote.foundation:foundation:1.0.0-alpha06")
  implementation("androidx.compose.remote:remote-creation-compose:1.0.0-alpha23")
  implementation("androidx.compose.remote:remote-player-compose:1.0.0-alpha23")
  implementation("androidx.compose.remote:remote-player-core:1.0.0-alpha23")
  implementation("androidx.glance.wear:wear:1.0.0-alpha22")
  implementation("androidx.glance.wear:wear-core:1.0.0-alpha22")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
  implementation("androidx.wear.compose:compose-foundation:1.7.2")
  implementation("androidx.wear.compose:compose-material3:1.7.2")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
