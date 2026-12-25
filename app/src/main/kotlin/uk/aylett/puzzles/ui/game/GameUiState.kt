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

import uk.aylett.puzzles.data.FailureReport
import uk.aylett.puzzles.engine.GameInfo
import uk.aylett.puzzles.engine.KeyHint
import uk.aylett.puzzles.engine.PuzzleFrame

/** Everything [uk.aylett.puzzles.ui.game.GameScreen] needs to render one turn of the game. */
data class GameUiState(
  val loading: Boolean = true,
  val game: GameInfo? = null,
  val frame: PuzzleFrame = PuzzleFrame(),
  val keyHints: List<KeyHint> = emptyList(),
  val toastMessage: String? = null,
  val failure: FailureReport? = null,
  val swapPressGesture: Boolean = false,
  val stylusTaps: Boolean = true,
  /** The board in words, for a screen reader; null when none does. Empty if the puzzle has none. */
  val boardLines: List<BoardLine>? = null,
)
