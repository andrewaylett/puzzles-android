plugins {
  `kotlin-dsl`
}

kotlin {
  jvmToolchain(21)
}

dependencies {
  implementation(libs.endive.build.time.compiler)
  implementation(libs.endive.wasm)
  implementation(libs.javaparser.core)
}

gradlePlugin {
  plugins {
    create("endiveCompile") {
      id = "uk.aylett.puzzles.endive"
      implementationClass = "uk.aylett.puzzles.build.EndiveCompilePlugin"
    }
  }
}
