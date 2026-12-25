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
package uk.aylett.puzzles.smoke

import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val APP = "uk.aylett.puzzles"

// Generous, as it costs nothing unless something is wrong, and an emulator can be very slow.
private const val TIMEOUT_MS = 30_000L

// Short and slow, so that nothing is carried past between one look at the screen and the next.
private const val SCROLL_PAGES = 0.5f
private const val SCROLL_SPEED = 1_500

/**
 * Opens each kind of screen for real, engine and all, to catch the dependency update that compiles
 * but crashes or draws nothing. What the screens then do is the business of the ViewModel tests and
 * of the engine's own device tests, so this stays small: every update waits for it to pass.
 *
 * The app is the minified release build, in a process of its own, so nothing here can refer to its
 * classes or resources: this sees only what is on the screen.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
  private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

  /** Cleared first, or the app reopens whichever game an earlier test left behind. */
  @Before
  fun startFromTheList() {
    device.wakeUp()
    // A slow emulator can report its own launcher as not responding, and that covers the app.
    device.findObject(ANR_WAIT)?.click()
    device.executeShellCommand("pm clear $APP")
    device.executeShellCommand("am start -W -n $APP/.MainActivity")
    waitFor(MENU)
  }

  @Test
  fun puzzlesOpenAndDraw() {
    // Solo has on-screen keys, Mines a status bar, and Pegs keeps blitters.
    for (name in listOf("Solo", "Mines", "Pegs")) {
      openPuzzle(name)
      device.pressBack()
      waitFor(MENU)
    }
  }

  @Test
  fun aTapReachesThePuzzle() {
    openPuzzle("Net")
    waitFor(undoButton(enabled = false))
    // The middle of the board is the middle of a tile, which a tap rotates.
    val board = waitFor(BOARD).visibleBounds
    device.click(board.centerX(), board.centerY())
    waitFor(undoButton(enabled = true))
  }

  @Test
  fun aCustomTypeCanBeChosenFromADropdown() {
    openPuzzle("Towers")
    click(By.desc("Type…"))
    waitFor(By.textContains("Easy"))
    scrollTo(By.text("Custom…"))
    click(By.text("Custom…"))

    // The difficulty: the value now, then the choice from the list it opens.
    click(By.text("Easy"))
    waitFor(By.text("Unreasonable"))
    click(By.text("Hard"))
    waitForNo(By.text("Unreasonable"))
    waitFor(By.text("Hard"))
    click(By.text("Apply"))
    waitForNo(By.text("Apply"))
    waitForBoard()
  }

  @Test
  fun settingsListsWhatThePuzzlesOffer() {
    openFromMenu("Settings")
    // Only there once every puzzle has been asked for its preferences.
    scrollTo(By.text("All puzzles"))
  }

  @Test
  fun appStatusOpens() {
    openFromMenu("App status")
    waitFor(By.text("Puzzle engine"))
  }

  @Test
  fun aboutOpens() {
    openFromMenu("About")
    waitFor(By.text("Acknowledgement"))
  }

  /** The description is on the icon, which is always enabled, and not on the button around it. */
  private fun undoButton(enabled: Boolean) = By.pkg(APP).enabled(enabled).hasChild(By.desc("Undo"))

  private fun openPuzzle(name: String) {
    // Filtered rather than scrolled to, as that is quicker and always lands on the row.
    waitFor(FILTER).text = name
    device.waitForIdle()
    waitUntil("$name in the list") {
      val row = device.findObjects(By.text(name)).firstOrNull { it.className != FILTER_CLASS }
      row?.click()
      row != null
    }
    waitForNo(MENU)
    waitFor(By.text(name))
    waitForBoard()
  }

  private fun openFromMenu(item: String) {
    click(MENU)
    click(By.text(item))
    waitForNo(MENU)
  }

  private fun waitForBoard() = waitUntil("the board to be drawn") { coloursOnBoard() > 1 }

  /**
   * How many colours are in the middle of the board, avoiding what the screen lays over its top.
   * The surface is filled with one colour until there is a puzzle to show, so one means none drawn.
   */
  private fun coloursOnBoard(): Int {
    val board = device.findObject(BOARD)?.visibleBounds ?: return 0
    val middle = Rect(board).apply { inset(width() / 4, height() / 4) }
    if (middle.isEmpty) return 0
    val screen =
      InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return 0
    val pixels = IntArray(middle.width() * middle.height())
    screen.getPixels(
      pixels,
      0,
      middle.width(),
      middle.left,
      middle.top,
      middle.width(),
      middle.height(),
    )
    return pixels.toSet().size
  }

  /**
   * Scrolls to [target], up and down until it turns up, as what it is in may still be loading.
   * `scrollUntil` is no use here: it flings, goes past the target and then never looks back.
   */
  private fun scrollTo(target: BySelector) {
    var direction = Direction.DOWN
    waitUntil("$target, scrolling") {
      if (device.hasObject(target)) return@waitUntil true
      val more =
        device
          .findObject(By.pkg(APP).scrollable(true))
          ?.scroll(direction, SCROLL_PAGES, SCROLL_SPEED)
      if (more == false) direction = Direction.reverse(direction)
      false
    }
  }

  private fun click(target: BySelector) = waitFor(target).click()

  private fun waitFor(target: BySelector) =
    device.wait(Until.findObject(target), TIMEOUT_MS) ?: fail("$target")

  private fun waitForNo(target: BySelector) =
    waitUntil("$target to go") { !device.hasObject(target) }

  private fun waitUntil(
    what: String,
    condition: () -> Boolean,
  ) {
    val deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000
    while (!condition()) {
      if (System.nanoTime() > deadline) fail(what)
      Thread.sleep(100)
    }
  }

  private fun fail(what: String): Nothing {
    val onScreen =
      device.findObjects(By.pkg(APP)).mapNotNull {
        runCatching { it.text ?: it.contentDescription }.getOrNull()
      }
    // Names the system's dialog or the lock screen, if one of those is what is in the way.
    val focus =
      device
        .executeShellCommand("dumpsys window displays")
        .lines()
        .map { it.trim() }
        .filter { it.startsWith("mCurrentFocus=") }
    throw AssertionError("Gave up waiting for $what. On screen: $onScreen. $focus")
  }

  private companion object {
    const val FILTER_CLASS = "android.widget.EditText"

    /** The list's overflow button, which no other screen describes this way. */
    val MENU: BySelector = By.pkg(APP).desc("More options")
    val FILTER: BySelector = By.pkg(APP).clazz(FILTER_CLASS)
    val ANR_WAIT: BySelector = By.res("android", "aerr_wait")
    val BOARD: BySelector = By.pkg(APP).clazz("android.view.SurfaceView")
  }
}
