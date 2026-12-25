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
package uk.aylett.puzzles.data

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GameDocumentsTest {
  @Test
  fun `a file up to the limit is read whole`() {
    val bytes = ByteArray(20_000) { it.toByte() }

    assertArrayEquals(bytes, bytes.inputStream().readAtMost(bytes.size))
  }

  @Test
  fun `a file over the limit is refused rather than truncated`() {
    assertNull(ByteArray(20_001).inputStream().readAtMost(20_000))
  }
}
