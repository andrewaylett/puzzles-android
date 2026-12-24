plugins {
  alias(libs.plugins.android.library)
  id("uk.aylett.puzzles.endive")
}

android {
  namespace = "uk.aylett.puzzles.engine"
  compileSdk = 37

  testOptions {
    // `android.util.Log` is only called when the module writes to stdout or stderr.
    unitTests.isReturnDefaultValues = true
  }

  defaultConfig {
    minSdk = 26
    consumerProguardFiles("consumer-rules.pro")
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // As in :app, for the instrumented test APK.
  packaging {
    resources.excludes += "/THIRD-PARTY.txt"
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

// The loader class Endive generates alongside the compiled bytecode is plain source, so it
// compiles here rather than arriving in the jar with the rest.
androidComponents {
  onVariants { variant ->
    variant.sources.java?.addGeneratedSourceDirectory(
      tasks.named("endiveCompile", uk.aylett.puzzles.build.EndiveCompileTask::class.java),
      uk.aylett.puzzles.build.EndiveCompileTask::sourcesDirectory,
    )
  }
}

endive {
  wasmFile.set(layout.projectDirectory.file("wasm/puzzles-midend.wasm"))
  moduleName.set("uk.aylett.puzzles.engine.wasm.PuzzlesModule")
  moduleInterface.set("uk.aylett.puzzles.engine.wasm.Puzzles")
}

dependencies {
  api(libs.endive.runtime)
  api(libs.endive.wasm)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.androidx.core.ktx)

  testImplementation(libs.junit.jupiter)
  testRuntimeOnly(libs.junit.platform.launcher)

  // The engine can only really be exercised on a device: it needs a dexed build of the translated
  // WASM, and the drawing backend needs a real android.graphics.Canvas.
  androidTestImplementation(libs.androidx.test.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach {
  useJUnitPlatform()
}
