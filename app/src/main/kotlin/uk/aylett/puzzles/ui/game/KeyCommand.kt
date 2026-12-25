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
import uk.aylett.puzzles.engine.Buttons

/** What a key on a keyboard, D-pad or game controller asks for while the board has focus. */
internal sealed interface KeyCommand {
  /** A key for the puzzle itself, in the mid-end's encoding. */
  data class Press(
    val button: Int,
  ) : KeyCommand

  data object Undo : KeyCommand

  data object Redo : KeyCommand

  data object NewGame : KeyCommand
}

/**
 * Translates an Android key press, or returns null for one the board has no use for, which must then
 * be left to the system: Back and the volume keys arrive here too, and Tab is how focus gets out of
 * the board, since the arrows belong to the puzzle.
 *
 * The mid-end does the rest itself: it takes Enter and Space for its two select buttons, both kinds
 * of delete, and any letter or digit the puzzle understands. The commands are ours to pick out, as
 * they do more here than the mid-end's own Ctrl shortcuts would (see `PuzzleSession.undo`).
 *
 * @param keyCode one of [KeyEvent]'s `KEYCODE_` values
 * @param character what the key types with the modifiers held, or 0
 */
internal fun translateKey(
  keyCode: Int,
  character: Int,
  ctrl: Boolean = false,
  shift: Boolean = false,
): KeyCommand? {
  val cursor =
    when (keyCode) {
      KeyEvent.KEYCODE_DPAD_UP -> Buttons.CURSOR_UP
      KeyEvent.KEYCODE_DPAD_DOWN -> Buttons.CURSOR_DOWN
      KeyEvent.KEYCODE_DPAD_LEFT -> Buttons.CURSOR_LEFT
      KeyEvent.KEYCODE_DPAD_RIGHT -> Buttons.CURSOR_RIGHT
      else -> null
    }
  if (cursor != null) {
    // Several puzzles drag or mark with a modified arrow.
    val modifiers = (if (ctrl) Buttons.MOD_CTRL else 0) or (if (shift) Buttons.MOD_SHFT else 0)
    return KeyCommand.Press(cursor or modifiers)
  }
  if (ctrl) {
    return when (keyCode) {
      KeyEvent.KEYCODE_Z -> if (shift) KeyCommand.Redo else KeyCommand.Undo
      KeyEvent.KEYCODE_Y -> KeyCommand.Redo
      KeyEvent.KEYCODE_N -> KeyCommand.NewGame
      else -> null
    }
  }
  return when (keyCode) {
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
    KeyEvent.KEYCODE_BUTTON_A,
    -> {
      KeyCommand.Press(Buttons.CURSOR_SELECT)
    }

    KeyEvent.KEYCODE_BUTTON_X -> {
      KeyCommand.Press(Buttons.CURSOR_SELECT2)
    }

    KeyEvent.KEYCODE_BUTTON_L1 -> {
      KeyCommand.Undo
    }

    KeyEvent.KEYCODE_BUTTON_R1 -> {
      KeyCommand.Redo
    }

    KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> {
      KeyCommand.Press('\b'.code)
    }

    // Marked as such because Inertia and others move diagonally with them.
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
      KeyCommand.Press(
        ('0'.code + keyCode - KeyEvent.KEYCODE_NUMPAD_0) or Buttons.MOD_NUM_KEYPAD,
      )
    }

    else -> {
      character.takeIf { it in PRINTABLE }?.let { KeyCommand.Press(it) }
    }
  }
}

private val PRINTABLE = ' '.code..'~'.code
