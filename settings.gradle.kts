@file:Suppress("UnstableApiUsage")

pluginManagement {
  includeBuild("build-logic")
  repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
  repositories {
    google()
    mavenCentral()
    exclusiveContent {
      forRepository {
        ivy("https://github.com/aylett/puzzles-wasm/releases/download") {
          name = "puzzlesWasmReleases"
          patternLayout { artifact("[revision]/[artifact].[ext]") }
          metadataSources { artifact() }
        }
      }
      filter { includeModule("com.github.aylett.puzzles-wasm", "puzzles-midend") }
    }
  }
}

rootProject.name = "puzzles"

include(":engine")
include(":app")
include(":smoke")
