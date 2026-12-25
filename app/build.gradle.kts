plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.aboutlibraries)
}

// Set by the release workflow, as YYYY.MMDD.N: the Nth release of that day, counting from 1.
// Everything else, including any build made by hand, is a development build.
val releaseVersion = providers.gradleProperty("releaseVersion").orNull

/**
 * Android only installs an update whose code is no lower than the installed one's, so this is the
 * version's digits as YYYYMMDDNN. That stays under Android's limit of 2,100,000,000 until 2100.
 */
fun versionCodeOf(version: String): Int {
  val match =
    requireNotNull(Regex("""(20\d\d)\.([1-9]\d{2,3})\.([1-9]\d?)""").matchEntire(version)) {
      "releaseVersion must be YYYY.MMDD.N, with N from 1 to 99, but was '$version'"
    }
  val (year, monthAndDay, number) = match.destructured
  return (year + monthAndDay.padStart(4, '0') + number.padStart(2, '0')).toInt()
}

android {
  namespace = "uk.aylett.puzzles"
  compileSdk {
    version = release(37) { minorApiLevel = 1 }
  }

  defaultConfig {
    applicationId = "uk.aylett.puzzles"
    minSdk = 26
    targetSdk = 37
    versionCode = releaseVersion?.let(::versionCodeOf) ?: 1
    versionName = releaseVersion ?: "development"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // For the smoke tests, which need an APK that can be installed. Releases are signed by the
      // release workflow instead, where the build never sees the key.
      if (providers.gradleProperty("signWithDebugKey").isPresent) {
        signingConfig = signingConfigs.getByName("debug")
      }
    }
  }

  buildFeatures {
    compose = true
  }

  testOptions {
    // So that logging from code under test (failure recovery logs what it recovered from) does
    // not throw "not mocked" from the android.jar stubs.
    unitTests.isReturnDefaultValues = true
  }

  // Both Endive jars we ship have one at the root, and duplicates fail the merge. They list no
  // third parties, only Endive's own modules, so no attribution is lost.
  packaging {
    resources.excludes += "/THIRD-PARTY.txt"
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

dependencies {
  implementation(project(":engine"))

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.datastore)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.work.runtime)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.kotlinx.coroutines.android)

  implementation(platform(libs.compose.bom))
  implementation(libs.compose.ui)
  implementation(libs.compose.ui.graphics)
  implementation(libs.compose.material3)
  implementation(libs.compose.material.icons.extended)
  implementation(libs.aboutlibraries.compose.m3)
  implementation(libs.compose.ui.tooling.preview)
  debugImplementation(libs.compose.ui.tooling)

  testImplementation(libs.junit.jupiter)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.mockk)
  testRuntimeOnly(libs.junit.platform.launcher)

  androidTestImplementation(platform(libs.compose.bom))
  androidTestImplementation(libs.androidx.test.junit)
  androidTestImplementation(libs.androidx.test.espresso.core)
}

aboutLibraries {
  collect {
    // The puzzle collection is compiled into the WASM blob, so no dependency graph can see it;
    // it is declared by hand here, with its MIT text, rather than only mentioned in prose.
    configPath = rootProject.layout.projectDirectory.dir("config/aboutlibraries")
  }
}

tasks.withType<Test>().configureEach {
  useJUnitPlatform()
}
