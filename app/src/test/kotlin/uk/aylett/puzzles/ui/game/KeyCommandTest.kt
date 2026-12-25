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
package uk.aylett.puzzles.ui.game

import android.view.KeyEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import uk.aylett.puzzles.engine.Buttons

class KeyCommandTest {
  @Test
  fun `arrows move the cursor and keep their modifiers`() {
    assertEquals(
      KeyCommand.Press(Buttons.CURSOR_LEFT),
      translateKey(KeyEvent.KEYCODE_DPAD_LEFT, 0),
    )
    assertEquals(
      KeyCommand.Press(Buttons.CURSOR_UP or Buttons.MOD_SHFT or Buttons.MOD_CTRL),
      translateKey(KeyEvent.KEYCODE_DPAD_UP, 0, ctrl = true, shift = true),
    )
  }

  @Test
  fun `the centre of a D-pad selects`() {
    assertEquals(
      KeyCommand.Press(Buttons.CURSOR_SELECT),
      translateKey(KeyEvent.KEYCODE_DPAD_CENTER, 0),
    )
  }

  @Test
  fun `what is typed reaches the puzzle as typed`() {
    assertEquals(KeyCommand.Press('5'.code), translateKey(KeyEvent.KEYCODE_5, '5'.code))
    assertEquals(
      KeyCommand.Press('M'.code),
      translateKey(KeyEvent.KEYCODE_M, 'M'.code, shift = true),
    )
    assertEquals(
      KeyCommand.Press('7'.code or Buttons.MOD_NUM_KEYPAD),
      translateKey(KeyEvent.KEYCODE_NUMPAD_7, '7'.code),
    )
  }

  @Test
  fun `the usual shortcuts work`() {
    assertEquals(KeyCommand.Undo, translateKey(KeyEvent.KEYCODE_Z, 0, ctrl = true))
    assertEquals(KeyCommand.Redo, translateKey(KeyEvent.KEYCODE_Z, 0, ctrl = true, shift = true))
    assertEquals(KeyCommand.Redo, translateKey(KeyEvent.KEYCODE_Y, 0, ctrl = true))
    assertEquals(KeyCommand.NewGame, translateKey(KeyEvent.KEYCODE_N, 0, ctrl = true))
  }

  @Test
  fun `keys the board has no use for are left to the system`() {
    assertNull(translateKey(KeyEvent.KEYCODE_BACK, 0))
    assertNull(translateKey(KeyEvent.KEYCODE_VOLUME_UP, 0))
    assertNull(translateKey(KeyEvent.KEYCODE_TAB, '\t'.code))
    assertNull(translateKey(KeyEvent.KEYCODE_C, 'c'.code, ctrl = true))
  }
}
