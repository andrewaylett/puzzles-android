/*
 * Copyright 2026 Andrew Aylett
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package uk.aylett.puzzles.ui.settings

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import uk.aylett.puzzles.EngineProvider
import uk.aylett.puzzles.data.AppPreferences
import uk.aylett.puzzles.engine.ConfigField
import uk.aylett.puzzles.engine.ConfigForm
import uk.aylett.puzzles.engine.GameInfo
import uk.aylett.puzzles.engine.PuzzleEngine
import uk.aylett.puzzles.engine.PuzzleSession

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
  private val dispatcher = StandardTestDispatcher()

  @BeforeEach
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @AfterEach
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun engineWhoseSessions(open: suspend () -> PuzzleSession) =
    mockk<PuzzleEngine> {
      // Two, as a setting in the only puzzle there is counts as both shared by all and unique to one.
      every { games } returns
        listOf(
          GameInfo(0, "First", false, false, false),
          GameInfo(1, "Second", false, false, false),
        )
      coEvery { openGame(any()) } coAnswers { open() }
    }

  @Test
  fun `the settings still load if the engine closes while they are being read`() =
    runTest(dispatcher) {
      val session =
        mockk<PuzzleSession>(relaxUnitFun = true) {
          coEvery { config(any()) } returns
            ConfigForm("Preferences", listOf(ConfigField.Toggle("Keep", "keep", true)))
        }
      val engines = mockk<EngineProvider>()
      coEvery { engines.engine() } returnsMany
        listOf(
          engineWhoseSessions { throw CancellationException("The task was rejected") },
          engineWhoseSessions { session },
        )
      val prefs =
        mockk<AppPreferences>(relaxUnitFun = true) {
          every { swapPressGesture } returns flowOf(false)
          every { stylusTaps } returns flowOf(true)
          every { sharedSettings } returns flowOf(emptyMap())
          coEvery { loadPrefs(any()) } returns null
        }
      val vm = SettingsViewModel(prefs, engines)

      vm.ensureCatalogue()

      val catalogue = vm.uiState.first { it.catalogue != null }.catalogue
      assertEquals(1, catalogue?.all?.size)
    }
}
