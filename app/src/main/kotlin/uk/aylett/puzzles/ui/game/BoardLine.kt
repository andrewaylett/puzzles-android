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

/** One line of a board, as it should be spoken. [number] counts from 1. */
data class BoardLine(
  val number: Int,
  val text: String,
)

/**
 * Turns the text form of a board, as upstream's "Copy" gives it, into lines to be read aloud.
 *
 * That text is laid out to be looked at, and a screen reader skips or runs together much of it. So
 * boxes drawn around cells become pauses, empty cells are said to be blank, and marks are named.
 * What a mark means is the puzzle's business: nothing here knows one puzzle from another.
 *
 * Empty lines are left out but still counted, as they are how some puzzles show an empty row.
 *
 * Not from resources, as the labels the puzzles supply are only in English too.
 */
internal fun describeBoard(text: String): List<BoardLine> {
  val rows = text.trimEnd('\n').lines().map { it.trimEnd() }
  val filled = rows.filter { it.isNotEmpty() }
  if (filled.isEmpty()) return emptyList()

  // Only a grid drawn around every cell is safe to drop. In Loopy, Palisade and the like the lines
  // are what the player is drawing.
  val ruled = filled.filter { '+' in it }
  val boxed = ruled.isNotEmpty() && ruled.all(::isRule)
  val barred = filled.all { it.startsWith("|") && it.endsWith("|") }

  // Same Game and Flood give each cell one character and nothing between, so a run of digits is
  // several cells rather than a number. Same Game's cleared cells are spaces, so the lack of any
  // is not the only sign.
  val packed = filled.none { ' ' in it } || filled.any { LONG_NUMBER in it }

  val described =
    when {
      boxed || barred -> rows.filterNot(::isRule).map(::describeCells)
      packed -> rows.map { row -> row.map { name(it.toString()) }.joinToString() }
      else -> describeSpaced(rows)
    }
  return described
    .mapIndexed { index, line -> BoardLine(index + 1, line) }
    .filter { it.text.isNotEmpty() }
}

private val LONG_NUMBER = Regex("[0-9]{4}")
private val BARS = Regex("\\|+")
private val INNER_SPACES = Regex("(?<=\\S) +(?=\\S)")
private val PARTS = Regex(" +|[0-9]+|[A-Za-z]+|-+|=+|.")

/** Whether [row] is a line drawn between rows of cells, such as `+---+---+` or `---+---`. */
private fun isRule(row: String): Boolean {
  val rule = row.trim()
  return rule.all { it in "+-=" } && '+' in rule.drop(1).dropLast(1)
}

/** Blanks are counted rather than repeated, which is quicker to hear and still gives a position. */
private fun describeCells(row: String): String {
  val split = row.trim().split(BARS).map { it.trim() }
  // A bar at either end is the side of the box, not the edge of another cell. Without one, it is a
  // clue that sits outside.
  val cells =
    split.filterIndexed { index, cell -> cell.isNotEmpty() || index in 1 until split.lastIndex }
  return buildList {
    var blanks = 0
    for (cell in cells + null) {
      if (cell != null && cell.isEmpty()) {
        blanks++
        continue
      }
      if (blanks > 0) add(if (blanks == 1) "blank" else "$blanks blanks")
      blanks = 0
      if (cell != null) add(describeTokens(cell, usualGap = narrowestGap(listOf(cell))))
    }
  }.joinToString()
}

private fun describeSpaced(rows: List<String>): List<String> {
  val indent = rows.filter { it.isNotEmpty() }.minOf { row -> row.indexOfFirst { it != ' ' } }
  val gap = narrowestGap(rows)
  return rows.map { describeTokens(it.drop(indent), gap) }
}

private fun narrowestGap(rows: List<String>): Int =
  rows.flatMap { row -> INNER_SPACES.findAll(row).map { it.value.length } }.minOrNull() ?: 1

/**
 * Names each part of [row]. Spaces wider than [usualGap] are given by their width, as the width is
 * what lines one row up with the next; how many cells that makes depends on the puzzle.
 */
private fun describeTokens(
  row: String,
  usualGap: Int,
): String {
  val groups = mutableListOf(mutableListOf<String>())
  for (part in PARTS.findAll(row)) {
    val text = part.value
    val width = text.length
    if (text.isNotBlank()) {
      groups.last() += name(text)
    } else if (width >= usualGap + 2 || part.range.first == 0) {
      groups += mutableListOf("gap of $width")
      groups += mutableListOf<String>()
    }
  }
  return groups.filter { it.isNotEmpty() }.joinToString { it.joinToString(" ") }
}

/** [part] is a number, a word or a single mark, or a mark drawn out into a line. */
private fun name(part: String): String = MARKS[part.first()] ?: part

private val MARKS =
  mapOf(
    ' ' to "blank",
    '.' to "dot",
    '-' to "dash",
    '|' to "bar",
    '+' to "plus",
    '=' to "equals",
    '#' to "hash",
    '*' to "star",
    '?' to "question mark",
    '!' to "exclamation mark",
    '/' to "slash",
    '\\' to "backslash",
    '_' to "underscore",
    '<' to "less than",
    '>' to "greater than",
    '^' to "caret",
    ':' to "colon",
    '~' to "tilde",
    '(' to "open bracket",
    ')' to "close bracket",
    '@' to "at",
  )
