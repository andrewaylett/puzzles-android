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

/** Boards here are as the puzzles' own `text_format` writes them. */
class BoardLineTest {
  private fun spoken(text: String) = describeBoard(text).map { "${it.number}: ${it.text}" }

  @Test
  fun aGridDrawnAroundTheCellsBecomesPauses() {
    val lightUp =
      """
      +-+-+-+-+
      | | |0| |
      +-+-+-+-+
      |1| |#|L|
      +-+-+-+-+
      """.trimIndent()

    assertEquals(listOf("1: 2 blanks, 0, blank", "2: 1, blank, hash, L"), spoken(lightUp + "\n"))
  }

  @Test
  fun cluesOutsideTheGridAreKept() {
    val pattern =
      """
      |     1  3
      |   +--+--+
      |2 1|  |##|
      |   +--+--+
      """.trimMargin()

    assertEquals(listOf("1: 1 3", "2: 2 1, blank, hash hash"), spoken(pattern))
  }

  @Test
  fun aGridWithoutSidesKeepsItsBlocksApart() {
    val solo = ". 9 | . .\n----+----\n1 . | 12 4\n"

    assertEquals(listOf("1: dot 9, dot dot", "2: 1 dot, 12 4"), spoken(solo))
  }

  @Test
  fun aGridOfBarsAloneIsCells() {
    assertEquals(listOf("1: 3, blank, 4", "2: 2 blanks, 1"), spoken("|3|| ||4|\n| || ||1|\n"))
  }

  @Test
  fun linesThePlayerDrawsAreNotTakenForTheGrid() {
    val palisade =
      """
      +---+---+
      | 2 | 3 |
      +   +---+
      |     1 |
      +---+---+
      """.trimIndent()

    assertEquals(
      listOf(
        "1: plus dash plus dash plus",
        "2: bar 2 bar 3 bar",
        "3: plus, gap of 3, plus dash plus",
        "4: bar, gap of 5, 1 bar",
        "5: plus dash plus dash plus",
      ),
      spoken(palisade),
    )
  }

  @Test
  fun packedCellsAreReadOneByOne() {
    assertEquals(listOf("1: dash, 1, 1", "2: question mark, 2, F"), spoken("-11\n?2F\n"))
  }

  @Test
  fun clearedCellsDoNotTurnPackedCellsIntoNumbers() {
    assertEquals(listOf("1: blank, 2, blank, 3", "2: 2, 1, 3, 1"), spoken(" 2 3\n2131\n"))
  }

  @Test
  fun numbersStayWhole() {
    assertEquals(listOf("1: 1 14", "2: 3, gap of 4, 2"), spoken(" 1 14\n 3    2\n"))
  }

  @Test
  fun emptyRowsAreLeftOutButCounted() {
    assertEquals(listOf("1: 3 1", "3: gap of 2, 2"), spoken(" 3 1 \n     \n   2 \n"))
  }

  @Test
  fun nothingIsSaidOfAnEmptyBoard() {
    assertEquals(emptyList<String>(), spoken("\n\n"))
  }
}
