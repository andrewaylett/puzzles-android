plugins {
  alias(libs.plugins.android.library)
  id("uk.aylett.puzzles.endive")
}

android {
  namespace = "uk.aylett.puzzles.engine"
  compileSdk {
    version = release(37) { minorApiLevel = 1 }
  }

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

// Fetched from the puzzles-wasm releases (the repository is declared in settings.gradle.kts).
val puzzlesWasm =
  configurations.create("puzzlesWasm") {
    isCanBeConsumed = false
    isTransitive = false
  }

endive {
  // -PpuzzlesWasmFile=/path/to/puzzles-midend.wasm tries out a local build, unchecked.
  val localWasm = providers.gradleProperty("puzzlesWasmFile")
  if (localWasm.isPresent) {
    wasmFile.set(file(localWasm.get()))
  } else {
    wasmFile.set(layout.file(puzzlesWasm.elements.map { it.single().asFile }))
    wasmSha256.set(libs.versions.puzzlesWasmSha256)
  }
  moduleName.set("uk.aylett.puzzles.engine.wasm.PuzzlesModule")
  moduleInterface.set("uk.aylett.puzzles.engine.wasm.Puzzles")
}

dependencies {
  puzzlesWasm(
    libs.versions.puzzlesWasm.map {
      "com.github.aylett.puzzles-wasm:puzzles-midend:$it@wasm"
    },
  )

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
