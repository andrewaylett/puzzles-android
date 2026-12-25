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

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

private const val LOG_TAG = "GameDocuments"

/** Far more than any save needs; the picker offers every file, including the wrong ones. */
internal const val MAX_IMPORT_BYTES = 4 * 1024 * 1024

/**
 * Writes an exported game to the document the player chose.
 *
 * The document belongs to some other app's provider, which may fail in ways of its own, so any
 * failure is reported to the caller rather than thrown.
 *
 * @return whether it was written.
 */
suspend fun ContentResolver.writeGame(
  uri: Uri,
  bytes: ByteArray,
): Boolean =
  attempt("write") {
    // Truncating, as "w" alone need not: a shorter save would keep the tail of a file it replaced.
    openOutputStream(uri, "wt")?.use {
      it.write(bytes)
      true
    }
  } ?: false

/** Reads a game to import, or null if it cannot be read or is too big to be one. */
suspend fun ContentResolver.readGame(uri: Uri): ByteArray? =
  attempt("read") { openInputStream(uri)?.use { it.readAtMost(MAX_IMPORT_BYTES) } }

private suspend fun <T> attempt(
  what: String,
  block: () -> T?,
): T? =
  withContext(Dispatchers.IO) {
    try {
      block()
    } catch (e: IOException) {
      Log.w(LOG_TAG, "Could not $what the chosen document", e)
      null
    } catch (e: RuntimeException) {
      // How a provider's own refusals (security, unsupported mode) reach us.
      Log.w(LOG_TAG, "The document's provider refused to $what it", e)
      null
    }
  }

/** Everything in the stream, or null if that is more than [limit] bytes. */
internal fun InputStream.readAtMost(limit: Int): ByteArray? {
  val out = ByteArrayOutputStream()
  val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
  while (true) {
    val n = read(buffer)
    if (n < 0) return out.toByteArray()
    if (out.size() + n > limit) return null
    out.write(buffer, 0, n)
  }
}
