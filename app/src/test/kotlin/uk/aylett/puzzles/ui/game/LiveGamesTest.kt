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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LiveGamesTest {
  private val released = mutableListOf<String>()
  private val live = LiveGames(limit = 2)

  private inner class Game(
    private val name: String,
  ) : ReleasableGame {
    override fun release() {
      released += name
    }
  }

  private val a = Game("a")
  private val b = Game("b")
  private val c = Game("c")

  @Test
  fun `the game left longest ago is released`() {
    live.resumed(a)
    live.resumed(b)
    assertEquals(emptyList<String>(), released)

    live.resumed(c)

    assertEquals(listOf("a"), released)
  }

  @Test
  fun `going back to a game keeps it`() {
    live.resumed(a)
    live.resumed(b)
    live.resumed(a)
    live.resumed(c)

    assertEquals(listOf("b"), released)
  }

  @Test
  fun `a released game counts afresh when it is next played`() {
    live.resumed(a)
    live.resumed(b)
    live.resumed(c)
    live.resumed(a)

    assertEquals(listOf("a", "b"), released)
  }

  @Test
  fun `a game that is gone takes up no room`() {
    live.resumed(a)
    live.resumed(b)
    live.forget(a)
    live.resumed(c)

    assertEquals(emptyList<String>(), released)
  }
}
