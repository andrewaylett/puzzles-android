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

/** A game that can give up what it holds in memory, and get it back from its save when needed. */
internal interface ReleasableGame {
  /** Asks for the game to be put away. It is free to refuse if it is in use after all. */
  fun release()
}

/**
 * Decides which of the games opened since the app started stay in memory, as each one's ViewModel
 * lives as long as the activity.
 *
 * Process-wide, and main thread only.
 */
internal class LiveGames(
  private val limit: Int = LIMIT,
) {
  // Most recently played first.
  private val recent = ArrayDeque<ReleasableGame>()

  /** [game] is on screen, which may leave another no longer worth keeping. */
  fun resumed(game: ReleasableGame) {
    recent.remove(game)
    recent.addFirst(game)
    while (recent.size > limit) recent.removeLast().release()
  }

  /** [game] is gone for good, and has nothing left to release. */
  fun forget(game: ReleasableGame) {
    recent.remove(game)
  }

  private companion object {
    // The one being played, and the one before it: glancing at another puzzle and going back should
    // not have to wait for a restore.
    const val LIMIT = 2
  }
}
