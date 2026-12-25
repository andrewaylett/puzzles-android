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
package uk.aylett.puzzles

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Opens each kind of screen for real, engine and all, to catch the dependency update that compiles
 * but crashes or draws nothing. What the screens then do is the business of the ViewModel tests and
 * of the engine's own device tests, so this stays small: every update waits for it to pass.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
  @get:Rule
  val compose = createAndroidComposeRule<MainActivity>()

  /** The app reopens the game last played, which may be one that an earlier test left behind. */
  @Before
  fun startFromTheList() {
    waitUntil("the app to load") {
      exists(described(R.string.action_more_options)) || exists(described(R.string.action_new_game))
    }
    if (exists(described(R.string.action_new_game))) goBackToTheList()
  }

  @Test
  fun puzzlesOpenAndDraw() {
    // Solo has on-screen keys, Mines a status bar, and Pegs keeps blitters.
    for (name in listOf("Solo", "Mines", "Pegs")) {
      openPuzzle(name)
      goBackToTheList()
    }
  }

  @Test
  fun aTapReachesThePuzzle() {
    openPuzzle("Net")
    // The middle of the board is the middle of a tile, which a tap rotates.
    val centre =
      compose.runOnIdle {
        val board = checkNotNull(findBoard())
        val location = IntArray(2).also(board::getLocationInWindow)
        Offset(location[0] + board.width / 2f, location[1] + board.height / 2f)
      }
    compose.onRoot().performTouchInput { click(centre) }
    waitFor(described(R.string.action_undo) and isEnabled())
  }

  @Test
  fun aCustomTypeCanBeChosenFromADropdown() {
    openPuzzle("Towers")
    click(described(R.string.action_type))
    val inDialog = hasAnyAncestor(isDialog())
    waitFor(inDialog and hasText("Easy", substring = true))
    val custom = hasText(string(R.string.action_custom))
    compose.onNode(inDialog and hasScrollToNodeAction()).performScrollToNode(custom)
    click(custom)

    click(hasText("Difficulty"))
    click(hasText("Hard"))
    waitFor(hasText("Difficulty") and hasText("Hard"))
    click(hasText(string(R.string.dialog_apply)))
    waitUntil("the dialog to close") { !exists(isDialog()) }
    waitForBoard("Towers")
  }

  @Test
  fun settingsListsWhatThePuzzlesOffer() {
    openFromMenu(R.string.action_settings)
    // Only there once every puzzle has been asked for its preferences.
    val section = hasText(string(R.string.settings_section_all))
    waitUntil("the settings to load") {
      runCatching { compose.onNode(hasScrollToNodeAction()).performScrollToNode(section) }.isSuccess
    }
    compose.onNode(section).assertIsDisplayed()
  }

  @Test
  fun appStatusOpens() {
    openFromMenu(R.string.action_app_status)
    waitFor(hasText(string(R.string.app_status_section_engine)))
  }

  @Test
  fun aboutOpens() {
    openFromMenu(R.string.action_about)
    waitFor(hasText(string(R.string.about_acknowledgement_title)))
  }

  private fun openPuzzle(name: String) {
    // Exact, as "Net" is also the start of "Netslide".
    val row = hasText(name)
    waitFor(hasScrollToNodeAction())
    compose.onNode(hasScrollToNodeAction()).performScrollToNode(row)
    click(row)
    waitForBoard(name)
  }

  private fun openFromMenu(
    @StringRes item: Int,
  ) {
    click(described(R.string.action_more_options))
    click(hasText(string(item)))
    waitUntil("the menu to close") { !exists(described(R.string.action_more_options)) }
  }

  private fun goBackToTheList() {
    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    waitFor(described(R.string.action_more_options))
  }

  /**
   * Waits for the pixels themselves: the board is presented from the engine thread to a surface that
   * Compose knows nothing about, so its semantics cannot say whether anything was drawn.
   */
  private fun waitForBoard(name: String) {
    waitFor(hasText(name))
    waitUntil("$name to draw") { coloursOnBoard() > 1 }
  }

  /** How many colours are on the board. An empty surface, or one flat colour, means none drawn. */
  private fun coloursOnBoard(): Int {
    val board = compose.runOnUiThread { findBoard() } ?: return 0
    if (board.width == 0 || board.height == 0 || !board.holder.surface.isValid) return 0
    val bitmap = Bitmap.createBitmap(board.width, board.height, Bitmap.Config.ARGB_8888)
    val copied = CountDownLatch(1)
    var result = PixelCopy.ERROR_UNKNOWN
    PixelCopy.request(
      board,
      bitmap,
      {
        result = it
        copied.countDown()
      },
      Handler(Looper.getMainLooper()),
    )
    if (!copied.await(5, TimeUnit.SECONDS) || result != PixelCopy.SUCCESS) return 0
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return pixels.toSet().size
  }

  private fun findBoard(view: View = compose.activity.window.decorView): SurfaceView? =
    when (view) {
      is SurfaceView -> {
        view
      }

      is ViewGroup -> {
        (0 until view.childCount).firstNotNullOfOrNull {
          findBoard(
            view.getChildAt(it),
          )
        }
      }

      else -> {
        null
      }
    }

  private fun string(
    @StringRes id: Int,
  ): String = compose.activity.getString(id)

  private fun described(
    @StringRes id: Int,
  ) = hasContentDescription(string(id))

  private fun click(matcher: SemanticsMatcher) {
    waitFor(matcher)
    compose.onNode(matcher).performClick()
  }

  private fun waitFor(matcher: SemanticsMatcher) =
    waitUntil(matcher.description) { exists(matcher) }

  // Generous, as it costs nothing unless something is wrong, and an emulator can be very slow.
  private fun waitUntil(
    what: String,
    condition: () -> Boolean,
  ) = compose.waitUntil("waiting for $what", timeoutMillis = 60_000, condition)

  private fun exists(matcher: SemanticsMatcher): Boolean =
    compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
}
