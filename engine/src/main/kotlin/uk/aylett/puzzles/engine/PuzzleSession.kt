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
package uk.aylett.puzzles.engine

import android.graphics.Bitmap
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.aylett.puzzles.engine.render.BitmapDrawingSink
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private const val DOMINOSA = "Dominosa"
private const val LOG_TAG = "PuzzleSession"

// How far (in 0..sqrt(3) RGB distance) a game may have moved the background we offered it.
private const val MAX_BACKGROUND_SHIFT = 0.15f

/** `PKR_SOME_EFFECT` from `puzzles.h`: the only `midend_process_key` result that changed anything. */
private const val PKR_SOME_EFFECT = 1

/** What the mid-end takes for new game, undo and redo when a puzzle has no other use for them. */
private val GAME_SHORTCUTS = "nNuUrR".map { it.code }.toSet()

/** Upstream's keyword for the "keep square selected after pencil mark" preference. */
private const val KEEP_PENCIL_HIGHLIGHT_KW = "pencil-keep-highlight"

/**
 * One game in progress: a `midend *` handle, the surface it draws into, and the published
 * [PuzzleFrame]s the UI observes.
 *
 * Everything that touches the mid-end runs on [engineThread]. [EngineHooks] is shared with every
 * other session on the same [PuzzleEngine], but only one session is ever "the one making a call"
 * at a time (calls are fully serialised), so installing this session's callbacks there for the
 * duration of its lifetime is enough — no per-call routing is needed.
 */
class PuzzleSession internal constructor(
  private val engineThread: EngineThread,
  private val hooks: EngineHooks,
  private val midend: WasmMidend,
  private val me: Int,
  val game: GameInfo,
  /**
   * Where a new game may come from instead of the generator, looked up each time so that it can be
   * attached to the engine after sessions already exist. Null for a session that must always
   * generate: the pool's own, which would otherwise take from the pool it is filling.
   */
  private val newGameSource: () -> NewGameSource? = { null },
) : AutoCloseable {
  private val _frames = MutableStateFlow(PuzzleFrame())
  val frames: StateFlow<PuzzleFrame> = _frames.asStateFlow()

  private val sink =
    BitmapDrawingSink(
      onFrame = { width, height ->
        framesPresented.incrementAndGet()
        publish { it.copy(width = width, height = height) }
      },
      onStatus = { text -> publish { it.copy(statusText = text) } },
    )

  // The mid-end asserts rather than returning an error if asked to draw, report a status or hand
  // back a game id before a game exists (`me->desc` is NULL until then), and an assert inside WASM
  // surfaces as an opaque "unreachable" trap. A session is deliberately created without generating
  // a game, so that the UI can restore a saved one instead of paying to generate a throwaway, and
  // this flag is what keeps that state legal.
  private var hasGame = false

  // The space the UI last offered us, remembered so that a change of parameters can re-run the
  // mid-end's sizing without waiting for a layout pass that will never come.
  private var viewportWidth = 0
  private var viewportHeight = 0
  private var density = 1f

  // floor(density), never less than 1. Several back ends draw fixed-pixel-sized UI elements —
  // untangle's grab-handle CIRCLE_RADIUS, for one — that don't scale with tile size, so sizing the
  // mid-end directly in physical pixels leaves those elements a fixed *physical* size that shrinks
  // as density rises. Instead the mid-end is sized in this reduced space, and every draw call the
  // sink receives is scaled back up by the same integer, growing those fixed-pixel elements with
  // density the way the rest of the puzzle already does. It must be an integer: the back ends tile
  // adjacent rectangles edge-to-edge in integer coordinates, and a fractional scale would land
  // those edges mid-pixel, seaming every cell boundary and disagreeing on blitter save/load
  // roundtrips (see AGENTS.md on the four games that keep blitters).
  private var scale = 1

  // [paused] is set from the UI thread (activity visibility) while [timerWanted] is set from the
  // engine thread (the mid-end's timer hooks, which fire mid-call), and [updateAnimating] combines
  // them. Without a common lock the two read-modify-write sequences interleave and can leave
  // [animating] contradicting the inputs — ticking while paused, or never restarting after a
  // resume. The lock is only ever held for these few field accesses, never across a call into
  // WASM, so the UI thread can't be made to wait on a long generation (see AGENTS.md on surface
  // locking for why that matters).
  private val timerLock = Any()
  private var paused = false
  private var timerWanted = false
  private var timerStartNanos = 0L

  // True whenever the mid-end wants a running timer and we're not backgrounded. Driven by
  // [onActivateTimer]/[onDeactivateTimer] (the mid-end's own signal that an animation or a
  // ticking game clock needs servicing) and by [setPaused] (the activity's visibility). The UI
  // owns *how fast* to call [tick] while this is true — see [tick]'s doc — this session only
  // says whether ticking should be happening at all.
  private val _animating = MutableStateFlow(false)
  val animating: StateFlow<Boolean> = _animating.asStateFlow()

  /**
   * Points the shared [EngineHooks] at this session. Sessions outlive their screens (a game's
   * ViewModel is kept when the player goes back to the list), so several can be alive at once on
   * one engine, and whichever installed itself last would otherwise receive every session's
   * drawing and timer callbacks: a Mines clock still ticking into the next puzzle's status bar, a
   * stale Netslide frame painted over whatever is open. Binding at the start of each call, on the
   * engine thread where calls are serialised, makes the callbacks belong to the caller.
   */
  private fun bindHooks() {
    hooks.drawingSink = sink
    hooks.onActivateTimer = ::onActivateTimer
    hooks.onDeactivateTimer = ::onDeactivateTimer
    hooks.onIdsChanged =
      { /* Nothing is cached from the id/seed today; ready for a future need. */ }
  }

  private suspend fun <T> onEngine(block: suspend () -> T): T =
    engineThread.run {
      // The handle is a pointer into memory that may hold something else by now. Cancelled, as when
      // the engine itself has closed: the caller is asking on behalf of a screen that has moved on.
      if (freed) throw CancellationException("The session has been closed")
      bindHooks()
      block()
    }

  // Engine thread only.
  private var freed = false

  /**
   * How many frames the mid-end has finished drawing, whether or not a surface was there to show
   * them. Kept out of [frames] so that equality there can drop redundant updates; tests and
   * diagnostics use it to see that drawing is happening.
   */
  val framesPresented = AtomicLong()

  private val _revision = MutableStateFlow(0L)

  /**
   * Counts the changes that would make [serialise] differ from what it returned before: moves,
   * undo and redo, a new or restored game, new parameters or preferences. Ticks never count.
   *
   * A counter rather than something derived from [frames], which `StateFlow` deduplicates (`canUndo`
   * stays true after the first move), so a change that leaves the frame equal would be invisible.
   * Kept here, next to the mid-end calls that make the changes, so that whoever persists the game
   * does not have to know about each of the routes in.
   */
  val revision: StateFlow<Long> = _revision.asStateFlow()

  private fun changed() = _revision.update { it + 1 }

  private fun publish(transform: (PuzzleFrame) -> PuzzleFrame) {
    _frames.update(transform)
  }

  /**
   * Starts presenting frames to [surface], filling what the puzzle doesn't cover with [background].
   * Safe to call from the UI thread, and again whenever the surface is resized.
   *
   * The surface is attached immediately, so the engine thread's very next frame reaches it, but the
   * current frame is repainted asynchronously on the engine thread, which owns the bitmap it comes
   * from. If the engine is busy generating a game, the surface stays blank until it is free.
   */
  fun attachSurface(
    surface: Surface,
    background: Int,
  ) {
    sink.presenter.attach(surface, background)
    sink.presenter.fillBlank()
    engineThread.scope.launch { sink.represent() }
  }

  /**
   * Stops using the surface. Once this returns the engine thread will not touch it again, which is
   * what `surfaceDestroyed` requires, so it may be called from there on the UI thread.
   *
   * @param wait false to let a frame already being posted finish in its own time, for a caller that
   *   only wants no more of them.
   */
  fun detachSurface(wait: Boolean = true) {
    sink.presenter.detach(wait)
  }

  /** A copy of the pixels last drawn, or null before the first frame. For tests and diagnostics. */
  suspend fun snapshot(): Bitmap? = onEngine { sink.snapshot() }

  private fun syncMeta() {
    if (!hasGame) return
    publish {
      it.copy(
        canUndo = midend.canUndo(me) || gameBefore != null,
        canRedo = midend.canRedo(me) || gameAfter != null,
        status = midend.status(me),
        hasStatusBar = midend.wantsStatusbar(me),
        gameId = midend.getGameId(me),
        background = backgroundArgb,
      )
    }
  }

  private var colourScheme = ColourScheme()
  private var backgroundArgb = 0

  // Entry 0 is the background by convention, but not in every game: Untangle's is a darker "system
  // background" and, themed, comes out black. A game's background is the colour we offered, give or
  // take what `game_mkhighlight` moves it by; anything further away isn't it.
  private fun screenBackground(entry0: Int): Int {
    fun channel(
      c: Int,
      shift: Int,
    ) = ((c shr shift) and 0xFF) / 255f
    var d = 0f
    for (shift in intArrayOf(16, 8, 0)) {
      val delta = channel(entry0, shift) - channel(colourScheme.background, shift)
      d += delta * delta
    }
    return if (kotlin.math.sqrt(d) < MAX_BACKGROUND_SHIFT) entry0 else colourScheme.background
  }

  private fun coloursFor(background: Int): FloatArray {
    hooks.defaultColour = background
    return midend.colours(me)
  }

  private fun applyPalette() {
    val packed =
      if (colourScheme.dark) {
        // Which entries are fixed colours, rather than derived from the default colour, can only
        // be found by asking twice; see ColourScheme.
        PaletteTransform.darken(
          reference = coloursFor(ColourScheme.LIGHT_BACKGROUND),
          themed = coloursFor(colourScheme.background),
        )
      } else {
        val rgb = coloursFor(colourScheme.background)
        IntArray(rgb.size / 3) { i -> PaletteTransform.pack(rgb.copyOfRange(i * 3, i * 3 + 3)) }
      }
    sink.setPalette(packed)
    // By convention entry 0 is the background. Whatever the game made of the colour we offered
    // (bevel derivation can shift it), the screen around the puzzle should match what it drew.
    val screen = screenBackground(packed[0])
    sink.presenter.setBackground(screen)
    // Published by [syncMeta], once the redraw has gone out: the UI repaints the screen around the
    // puzzle when this changes, and doing it ahead of the surface shows one colour then the other.
    backgroundArgb = screen
  }

  /** Re-colours the game to suit the app's theme. Safe before a game exists or is sized. */
  suspend fun setColourScheme(scheme: ColourScheme) =
    onEngine {
      if (scheme == colourScheme) return@onEngine
      colourScheme = scheme
      if (!isSized()) return@onEngine
      applyPalette()
      forceRedraw()
      redrawAndSync()
    }

  // A mid-end that has not been through midend_size has a tile size of 0, and back ends divide
  // that up without checking: Solo's pencil-mark layout asserts `pbest > 0`, and the others
  // quietly draw nothing. A restore reaches here before the UI has told us its viewport, so
  // drawing is deferred until `resize` has sized the game, which redraws it itself.
  private fun isSized() = hasGame && midend.tilesize(me) > 0

  private fun forceRedraw() {
    if (isSized()) midend.forceRedraw(me)
  }

  private fun redrawAndSync() {
    if (!isSized()) return
    midend.redraw(me)
    syncMeta()
  }

  /**
   * Generates a game, and records that one now exists.
   *
   * Every route to a playable state goes through here or through a successful restore, so that
   * [hasGame] cannot drift out of step with the mid-end.
   */
  private fun startNewGame(fromSource: Boolean = false) {
    if (fromSource && startPregeneratedGame()) return
    midend.newGame(me)
    hasGame = true
    changed()
  }

  /**
   * Starts the next game from [NewGameSource], if there is one for the current parameters.
   *
   * A pre-generated game is a full save, so it carries the seed and the solver's auxiliary
   * information that a bare game id would lose (Solve would then fail for games that cannot
   * re-derive the answer). The source has already deleted the entry by the time it is returned: a
   * save that traps the engine must not be offered again, or it would loop.
   *
   * A save the mid-end rejects is not an error for the player, who asked for a game and still gets
   * one; it falls through to generating.
   *
   * Only for routes where the player is asking for a *new* game with the current parameters. Entering
   * a game id or seed names a particular game and must never be answered with a different one.
   */
  private fun startPregeneratedGame(): Boolean {
    // A game with no settings form has nothing to key a pre-generated game on.
    if (!game.canConfigure) return false
    val source = newGameSource() ?: return false
    val saved =
      source.take(game.name, readConfigForm(ConfigSection.SETTINGS).fields) ?: return false
    val error = midend.deserialise(me, saved)
    if (error != null) {
      Log.w(LOG_TAG, "Discarding a pre-generated ${game.name} the mid-end rejected: $error")
      return false
    }
    hasGame = true
    changed()
    return true
  }

  // The games either side of this one, as saves, for undoing past its first move or redoing past its
  // last. See [replaceGame].
  private var gameBefore: ByteArray? = null
  private var gameAfter: ByteArray? = null

  /**
   * Runs [start], which puts another game in place of this one, so that undo can bring this one
   * back. @return the error from [start], in which case nothing was replaced.
   *
   * New game sits beside undo, and one stray tap should not cost a game. The mid-end has an undo for
   * this of its own, but it does not cover a pre-generated game (restoring any save discards it) nor
   * a change of parameters, so we keep the outgoing game ourselves whichever way the new one comes.
   *
   * [start] has to include any change to the parameters: a save records those in force, so one made
   * after they had changed would claim the old game had been played with the new ones.
   */
  private fun replaceGame(start: () -> String?): String? {
    val outgoing = if (hasGame) midend.serialise(me) else null
    val error = start()
    if (error != null) return error
    // Drops the mid-end's own undo, or it would answer first and there would be two to step through.
    if (midend.canUndo(me) && outgoing != null) midend.deserialise(me, midend.serialise(me))
    gameBefore = outgoing
    gameAfter = null
    return null
  }

  /** Swaps in [save], a neighbour of the current game, returning the current one to go back to. */
  private fun swapGame(save: ByteArray): ByteArray? {
    val current = midend.serialise(me)
    val error = midend.deserialise(me, save)
    if (error != null) {
      Log.w(LOG_TAG, "Could not go back to another ${game.name}: $error")
      return null
    }
    changed()
    applySize()
    applyPalette()
    forceRedraw()
    redrawAndSync()
    return current
  }

  private fun setBusy(busy: Boolean) {
    publish { it.copy(busy = busy) }
  }

  /**
   * Re-runs the mid-end's sizing for the current viewport and parameters.
   *
   * This has to happen whenever the *parameters* change as well as whenever the viewport does: a
   * different preset means a different grid, hence a different tile size and surface. Upstream
   * does the same thing — `menu_config_event` in `gtk.c` calls `resize_fe()` immediately after
   * `midend_new_game()`. Miss it and the new game is drawn at the old tile size into a surface
   * sized for the old parameters, which `Canvas` silently clips.
   *
   * `user_size = true` makes the mid-end search for the *largest* tile size that fits, rather than
   * capping at the game's preferred size; the preferred size is tuned for a desktop window and
   * leaves a small grid as a postage stamp on a phone. What it returns is what it will actually
   * draw — usually a little smaller than offered — so the surface is allocated to that.
   */
  private fun applySize() {
    // midend_size finishes by calling the back end's set_size on the current draw state, and
    // midend_new leaves that NULL until a game exists — so sizing before generating hands the back
    // end a NULL draw state. Upstream orders it the other way round for exactly this reason
    // (emcc.c creates the game, *then* sets the canvas size). The games that keep blitters —
    // Inertia, Map, Pegs and Signpost — are the ones that notice, via an assert in set_size.
    if (!hasGame) return
    if (viewportWidth <= 0 || viewportHeight <= 0) return
    // Before sizing, not after: set_size may allocate blitters, which are sized by this scale.
    sink.useScale(scale)
    val (drawWidth, drawHeight) =
      midend.size(
        me,
        viewportWidth / scale,
        viewportHeight / scale,
        userSize = true,
        devicePixelRatio = density.toDouble(),
      )
    sink.resize(drawWidth * scale, drawHeight * scale, scale)
  }

  suspend fun resize(
    widthPx: Int,
    heightPx: Int,
    density: Float = 1f,
  ) = onEngine {
    // Recorded even when there is no game yet: whichever call generates the first one will size it
    // to this viewport, so an early resize is remembered rather than lost.
    viewportWidth = widthPx
    viewportHeight = heightPx
    this.density = density
    this.scale = density.toInt().coerceAtLeast(1)
    if (!hasGame) return@onEngine
    applySize()
    applyPalette()
    forceRedraw()
    redrawAndSync()
  }

  suspend fun newGame() =
    onEngine {
      setBusy(true)
      replaceGame {
        startNewGame(fromSource = true)
        null
      }
      applySize()
      applyPalette()
      forceRedraw()
      redrawAndSync()
      setBusy(false)
    }

  suspend fun restart() =
    onEngine {
      midend.restartGame(me)
      gameAfter = null
      changed()
      redrawAndSync()
    }

  /** Undoes the last move, or at the start of a game goes back to the one before it. */
  suspend fun undo() =
    onEngine {
      val before = gameBefore
      if (before == null || midend.canUndo(me)) {
        processKey(0, 0, Buttons.UI_UNDO)
      } else {
        // One step only: the game before that was forgotten when this one's predecessor was replaced.
        gameBefore = null
        gameAfter = swapGame(before)
        syncMeta()
      }
    }

  suspend fun redo() =
    onEngine {
      val after = gameAfter
      if (after == null || midend.canRedo(me)) {
        processKey(0, 0, Buttons.UI_REDO)
      } else {
        gameAfter = null
        gameBefore = swapGame(after)
        syncMeta()
      }
    }

  /** @return an error message, or null on success. */
  suspend fun solve(): String? =
    onEngine {
      setBusy(true)
      val error = midend.solve(me)
      if (error == null) {
        gameAfter = null
        changed()
      }
      redrawAndSync()
      setBusy(false)
      error
    }

  // The newest drag the engine thread has not yet processed. A drag is a position report, not a
  // command: if the engine falls behind (a slow redraw, a tick in front of us) the intermediate
  // positions are worthless, and replaying them one redraw each is exactly what makes a dragged
  // piece trail the finger by an ever-growing margin. So drags overwrite one another here, and the
  // engine always acts on the latest position.
  private val pendingDrag = AtomicReference<PointerEvent?>(null)

  private data class PointerEvent(
    val code: Int,
    val x: Int,
    val y: Int,
  )

  /** @param x @param y physical pixels within the rendered bitmap, as the UI hands them to us. */
  suspend fun pointer(
    action: PointerAction,
    button: PointerButton,
    x: Int,
    y: Int,
    stylus: Boolean = false,
  ) {
    // Floor, not truncate: a drag just off the top or left edge is negative, and rounding it
    // towards zero would report it as inside the first cell.
    val event =
      PointerEvent(
        buttonCode(action, button, stylus),
        Math.floorDiv(x, scale),
        Math.floorDiv(y, scale),
      )
    if (action == PointerAction.DRAG) {
      // Only the call that finds the slot empty queues a task; later drags just replace the
      // contents and are picked up by the task already waiting.
      if (pendingDrag.getAndSet(event) != null) return
      onEngine {
        pendingDrag.getAndSet(null)?.let { processPointer(it) }
      }
    } else {
      // Taken now, on the caller's thread, rather than inside the task: a drag arriving after this
      // event must not be hoisted ahead of it by the drag task still waiting in the queue. The
      // taken drag is replayed first so the press/release still sees the position it follows.
      val stale = pendingDrag.getAndSet(null)
      onEngine {
        stale?.let { processPointer(it) }
        processPointer(event)
      }
    }
  }

  /** Engine thread only. Redraws whatever the outcome, since a no-effect key can still move a cursor. */
  private fun processKey(
    x: Int,
    y: Int,
    code: Int,
  ) {
    val result = midend.processKey(me, x, y, code)
    if (result == PKR_SOME_EFFECT) {
      changed()
      // As a move discards the moves after it. This also counts moving a cursor, which the result
      // cannot tell apart; all it costs is the way forward to a game already backed out of.
      if (code != Buttons.UI_UNDO && code != Buttons.UI_REDO) gameAfter = null
    }
    redrawAndSync()
  }

  private fun processPointer(event: PointerEvent) {
    processKey(event.x, event.y, event.code)
  }

  suspend fun key(button: Int) =
    onEngine {
      if (!hasGame) return@onEngine
      val id = midend.getGameId(me)
      processKey(0, 0, button)
      // The mid-end has single-key shortcuts of its own (a preference), so typing can start a new
      // game or go back to one. It keeps its own undo for those, which ours would only confuse.
      // Only for those keys, as Mines' id also changes when its first square is opened.
      if (button in GAME_SHORTCUTS && midend.getGameId(me) != id) {
        gameBefore = null
        gameAfter = null
        syncMeta()
      }
    }

  suspend fun presets(): List<PresetEntry> =
    onEngine {
      val menu = midend.getPresets(me)
      // Reading a preset's parameters means loading them into the mid-end, which is the only way to
      // see them; put the current ones back afterwards. midend_set_config only records parameters,
      // so the game in progress is undisturbed.
      val original = readConfigForm(ConfigSection.SETTINGS).fields
      try {
        readPresetMenu(menu)
      } finally {
        writeConfig(ConfigSection.SETTINGS, original)
      }
    }

  private fun readPresetMenu(menu: Int): List<PresetEntry> {
    if (menu == 0) return emptyList()
    val n = midend.presetMenuNEntries(menu)
    return (0 until n).map { i ->
      val title = midend.presetMenuEntryTitle(menu, i)
      val submenu = midend.presetMenuEntrySubmenu(menu, i)
      if (submenu != 0) {
        PresetEntry.Submenu(title, readPresetMenu(submenu))
      } else {
        val id = midend.presetMenuEntryId(menu, i)
        midend.setParams(me, midend.presetMenuLookupById(menu, id))
        val settings = readConfigForm(ConfigSection.SETTINGS).fields
        PresetEntry.Preset(portraitTitle(title, settings), id)
      }
    }
  }

  /**
   * Presets are applied transposed (see [applyPreset]), so the mid-end's parameters no longer match
   * the preset the user picked and `midend_which_preset` reports -1. Transposing them back for the
   * duration of the lookup recovers it; `midend_set_config` only records parameters, so doing this
   * does not disturb the game in progress.
   */
  suspend fun currentPresetId(): Int =
    onEngine {
      val direct = midend.whichPreset(me)
      if (direct != -1) return@onEngine direct
      val original = readConfigForm(ConfigSection.SETTINGS).fields
      val swapped = transposed(original, onlyIfLandscape = false) ?: return@onEngine direct
      if (writeConfig(ConfigSection.SETTINGS, swapped) != null) return@onEngine direct
      try {
        midend.whichPreset(me)
      } finally {
        writeConfig(ConfigSection.SETTINGS, original)
      }
    }

  /** Engine thread only. Makes preset [id] the current parameters without generating a game. */
  private fun selectPreset(id: Int) {
    val menu = midend.getPresets(me)
    val params = midend.presetMenuLookupById(menu, id)
    midend.setParams(me, params)
    // Presented as portrait, so play as portrait: see [transposed].
    transposed(readConfigForm(ConfigSection.SETTINGS).fields)?.let {
      writeConfig(ConfigSection.SETTINGS, it)
    }
  }

  /**
   * Makes preset [id] the current parameters exactly as [applyPreset] would, but generates nothing.
   * For pre-generation, which must key its games on the parameters the player will really get.
   */
  suspend fun selectPresetParams(id: Int) = onEngine { selectPreset(id) }

  /**
   * Records [fields] as the current settings without generating a game, as [applyConfig] does for
   * the settings section before it generates. @return an error message, or null on success.
   */
  suspend fun selectSettings(fields: List<ConfigField>): String? =
    onEngine { writeConfig(ConfigSection.SETTINGS, fields) }

  /**
   * Generates a game for the current parameters and returns it as a save, without sizing or
   * drawing it: generation needs no viewport, and the result is for [NewGameSource] to hand to a
   * session that will size it itself. Never consults the source, which is what this fills.
   */
  suspend fun generateSave(): ByteArray =
    onEngine {
      startNewGame(fromSource = false)
      midend.serialise(me)
    }

  suspend fun applyPreset(id: Int) =
    onEngine {
      setBusy(true)
      replaceGame {
        selectPreset(id)
        startNewGame(fromSource = true)
        null
      }
      applySize()
      applyPalette()
      forceRedraw()
      redrawAndSync()
      setBusy(false)
    }

  suspend fun config(section: Int): ConfigForm = onEngine { readConfigForm(section) }

  /** Engine thread only. */
  private fun readConfigForm(section: Int): ConfigForm {
    val (cfg, title) = midend.getConfig(me, section)
    try {
      return ConfigForm(title, readConfigFields(cfg, readKeywords = section == ConfigSection.PREFS))
    } finally {
      midend.freeCfg(cfg)
    }
  }

  /**
   * @param readKeywords upstream only sets `config_item.kw` for preferences, which need it to be
   *   saved. Settings items are allocated with `snewn` and left uninitialised, so reading their
   *   keyword dereferences whatever the heap held (Dominosa's, for one, is junk that traps with an
   *   out-of-bounds read). The field is empty for those.
   */
  private fun readConfigFields(
    cfg: Int,
    readKeywords: Boolean,
  ): List<ConfigField> {
    val fields = mutableListOf<ConfigField>()
    var i = 0
    while (true) {
      val type = midend.configItemType(cfg, i)
      if (type == ConfigType.END) break
      val name = midend.configItemName(cfg, i)
      val keyword = if (readKeywords) midend.configItemKw(cfg, i) else ""
      fields +=
        when (type) {
          ConfigType.STRING -> {
            ConfigField.Text(name, keyword, midend.configItemStringValue(cfg, i))
          }

          ConfigType.BOOLEAN -> {
            ConfigField.Toggle(name, keyword, midend.configItemBoolValue(cfg, i))
          }

          ConfigType.CHOICES -> {
            val raw = midend.configItemChoices(cfg, i)
            val delimiter = raw.first()
            val options = raw.substring(1).split(delimiter)
            ConfigField.Choice(name, keyword, options, midend.configItemChoiceSelected(cfg, i))
          }

          else -> {
            error("unexpected config_item type $type at index $i")
          }
        }
      i++
    }
    return fields
  }

  /** @return an error message, or null on success. */
  suspend fun applyConfig(
    section: Int,
    fields: List<ConfigField>,
  ): String? =
    onEngine {
      val changesGame = section != ConfigSection.PREFS
      if (changesGame) setBusy(true)
      val error =
        if (changesGame) {
          replaceGame {
            writeConfig(section, fields).also {
              // Only the settings section asks for a *kind* of game. The seed and description
              // sections name one, which a pre-generated game would not be.
              if (it == null) startNewGame(fromSource = section == ConfigSection.SETTINGS)
            }
          }
        } else {
          writeConfig(section, fields)
        }
      if (error == null) {
        // midend_set_config only records the new settings; it never generates. Upstream's own
        // front ends call midend_new_game afterwards for every section except preferences (see
        // menu_config_event in gtk.c), and preferences are excluded because they change only how
        // an existing game is presented, not what it is.
        // Preferences are saved beside the game, so they count as a change too.
        changed()
        if (changesGame) {
          applySize()
          applyPalette()
          forceRedraw()
        }
        redrawAndSync()
      }
      if (changesGame) setBusy(false)
      error
    }

  /** Engine thread only. @return an error message, or null on success. */
  private fun writeConfig(
    section: Int,
    fields: List<ConfigField>,
  ): String? {
    val (cfg, _) = midend.getConfig(me, section)
    try {
      fields.forEachIndexed { i, field ->
        when (field) {
          is ConfigField.Text -> midend.configItemSetString(cfg, i, field.value)
          is ConfigField.Toggle -> midend.configItemSetBool(cfg, i, field.value)
          is ConfigField.Choice -> midend.configItemSetChoice(cfg, i, field.selected)
        }
      }
      return midend.setConfig(me, section, cfg)
    } finally {
      midend.freeCfg(cfg)
    }
  }

  suspend fun keyHints(): List<KeyHint> =
    onEngine {
      val (keys, n) = midend.requestKeys(me)
      try {
        val hints =
          (0 until n).map { i ->
            val button = midend.keyLabelButton(keys, i)
            val text = midend.keyLabelText(keys, i) ?: midend.currentKeyLabel(me, button)
            KeyHint(text, button)
          }
        hints.ifEmpty { numberHighlightHints() }
      } finally {
        midend.freeKeys(keys, n)
      }
    }

  /**
   * Dominosa lets you highlight up to two numbers by typing them, but its back end requests no
   * keys, so without this the only route is a long-press dead-centre on a digit — undiscoverable,
   * and the digits are the only way to highlight on a board where that is awkward to hit. The
   * highest number comes from the current settings rather than the game id because the id's
   * encoding is the back end's business. Digits are single keystrokes, so a board with numbers
   * above 9 gets chips for 0–9 only; the rest remain reachable by long-press.
   *
   * Engine thread only.
   */
  private fun numberHighlightHints(): List<KeyHint> {
    if (game.name != DOMINOSA) return emptyList()
    val max =
      readConfigForm(ConfigSection.SETTINGS)
        .fields
        .filterIsInstance<ConfigField.Text>()
        .firstOrNull()
        ?.value
        ?.toIntOrNull() ?: return emptyList()
    return (0..minOf(max, 9)).map { KeyHint(it.toString(), '0'.code + it) }
  }

  /** @return the current game's id, or an empty string if no game has been generated yet. */
  suspend fun gameId(): String = onEngine { if (hasGame) midend.getGameId(me) else "" }

  /** @return an error message, or null on success. */
  suspend fun setGameId(id: String): String? =
    onEngine {
      setBusy(true)
      // midend_game_id only parses and stores the id; it does not generate. Upstream always
      // follows a successful call with midend_new_game (see gtk.c), and without it the mid-end is
      // left with a description but no game, which asserts the moment anything tries to draw.
      val error =
        replaceGame {
          midend.gameId(me, id).also { if (it == null) startNewGame() }
        }
      if (error == null) {
        applySize()
        applyPalette()
        forceRedraw()
        redrawAndSync()
      }
      setBusy(false)
      error
    }

  suspend fun textFormat(): String? =
    onEngine {
      if (!midend.canFormatAsTextNow(me)) null else midend.textFormat(me)
    }

  suspend fun serialise(): ByteArray = onEngine { midend.serialise(me) }

  /** @return an error message, or null on success. */
  suspend fun deserialise(bytes: ByteArray): String? =
    onEngine {
      setBusy(true)
      try {
        val outgoing = if (hasGame) midend.serialise(me) else null
        val error = midend.deserialise(me, bytes)
        if (error == null) {
          gameBefore = outgoing
          gameAfter = null
          // A restored save *is* a game, so this is the other legitimate route to hasGame.
          hasGame = true
          changed()
          applySize()
          applyPalette()
          forceRedraw()
          redrawAndSync()
          // Not part of the redraw above, which does nothing until the game is sized, and a restore
          // comes first. The status needs no size, and the save already knows whether it was won,
          // which the owner reads straight away to decide whether the game is worth resuming.
          syncMeta()
        }
        error
      } finally {
        setBusy(false)
      }
    }

  suspend fun savePrefs(): ByteArray = onEngine { midend.savePrefs(me) }

  /**
   * Whether the engine this session belongs to has been closed, after which every call into it
   * would be rejected. The shared engine is recycled when the UI is hidden, and the owner is told
   * asynchronously, so it can still be holding a dead session when the screen comes back.
   */
  val engineClosed: Boolean get() = engineThread.isClosed

  /** The game and its preferences, as written by [serialise] and [savePrefs]. */
  class SavedState(
    val game: ByteArray,
    val prefs: ByteArray,
  )

  /**
   * [serialise] and [savePrefs] as a single engine-thread task, or null if there is no game to
   * save: before the first one is generated, or once the session has been closed. Serialising then
   * would trip an assert in the C (or read a freed mid-end), and a save queued behind a debounce
   * can easily arrive late enough to find itself there.
   *
   * One task, so that both halves describe the same moment and the whole is queued synchronously,
   * before the engine can be closed: closing lets already-queued work finish but refuses anything
   * new, so two separate calls could lose the second.
   */
  suspend fun saveState(): SavedState? =
    engineThread.run {
      // Not onEngine: a closed session has no game either, and nothing to save is an answer.
      if (hasGame) {
        bindHooks()
        SavedState(midend.serialise(me), midend.savePrefs(me))
      } else {
        null
      }
    }

  suspend fun loadPrefs(bytes: ByteArray) =
    onEngine {
      // wasmmid_load_prefs can report an error, but loadPrefs has no error channel of its own since
      // bad/foreign prefs are not something the UI needs to act on: log it so it isn't silent.
      val error = midend.loadPrefs(me, bytes)
      if (error != null) {
        Log.w(LOG_TAG, "loadPrefs: $error")
      }
    }

  /**
   * Applies this front end's preference defaults, for a game with no saved preferences.
   *
   * Upstream defaults `pencil-keep-highlight` off, which suits a mouse but not a finger: tapping a
   * square and then a digit in pencil mode drops the selection after every mark, so adding several
   * marks to one square means re-selecting it each time. Games without the preference are
   * unaffected.
   */
  suspend fun applyPrefDefaults() =
    onEngine {
      val (cfg, _) = midend.getConfig(me, ConfigSection.PREFS)
      try {
        var changed = false
        var i = 0
        while (midend.configItemType(cfg, i) != ConfigType.END) {
          if (midend.configItemKw(cfg, i) == KEEP_PENCIL_HIGHLIGHT_KW) {
            midend.configItemSetBool(cfg, i, true)
            changed = true
          }
          i++
        }
        if (changed) {
          val error = midend.setConfig(me, ConfigSection.PREFS, cfg)
          if (error != null) Log.w(LOG_TAG, "applyPrefDefaults: $error")
        }
      } finally {
        midend.freeCfg(cfg)
      }
    }

  /** Stops or resumes ticking as the activity comes and goes. */
  fun setPaused(paused: Boolean) =
    synchronized(timerLock) {
      this.paused = paused
      updateAnimating()
    }

  private fun onActivateTimer() =
    synchronized(timerLock) {
      timerWanted = true
      updateAnimating()
    }

  private fun onDeactivateTimer() =
    synchronized(timerLock) {
      timerWanted = false
      updateAnimating()
    }

  // Callers hold [timerLock].
  private fun updateAnimating() {
    val next = timerWanted && !paused
    // Rebase the delta clock whenever ticking (re)starts, whether that's the mid-end asking for a
    // fresh animation or the activity coming back to the foreground — either way, time spent not
    // ticking must not show up as a single huge delta in the next tick() (see tick()'s doc).
    if (next && !_animating.value) {
      timerStartNanos = System.nanoTime()
    }
    _animating.value = next
  }

  /**
   * Ticks [WasmMidend.timer] once and redraws, for the UI's animation pacing loop to call
   * repeatedly while [animating] is true.
   *
   * This session only decides *whether* ticking should be happening ([animating]); how fast to
   * call this while it's true — vsync-paced during genuine animation, backed off to a slow poll
   * once nothing is visibly changing — is a UI-thread concern (`Choreographer`/frame timing), so
   * it lives in the caller rather than here. midend_timer takes the time since the *previous*
   * tick, not since the timer started: it does `me->anim_pos += tplus`. Passing cumulative time
   * would race every animation to its end and make in-game clocks (Mines, Inertia) run
   * quadratically fast — so the delta is measured fresh every call, however often that is.
   *
   * @return whether the mid-end painted anything, so the caller can tell an idle timer (a ticking
   *   game clock with nothing else moving) from a genuinely animating one.
   */
  suspend fun tick(): Boolean =
    onEngine {
      if (!hasGame) return@onEngine false
      val delta =
        synchronized(timerLock) {
          if (!timerWanted || paused) return@onEngine false
          val now = System.nanoTime()
          ((now - timerStartNanos) / 1_000_000_000f).also { timerStartNanos = now }
        }
      midend.timer(me, delta)
      redrawAndSync()
      sink.consumeChanged()
    }

  private fun buttonCode(
    action: PointerAction,
    button: PointerButton,
    stylus: Boolean,
  ): Int {
    val base =
      when (button) {
        PointerButton.LEFT -> 0
        PointerButton.MIDDLE -> 1
        PointerButton.RIGHT -> 2
      }
    // LEFT_BUTTON, MIDDLE_BUTTON, RIGHT_BUTTON, then the same order for _DRAG, then _RELEASE: see
    // the Buttons object.
    val offset =
      when (action) {
        PointerAction.DOWN -> 0
        PointerAction.DRAG -> 3
        PointerAction.UP -> 6
      }
    val modifier = if (stylus) Buttons.MOD_STYLUS else 0
    return Buttons.LEFT_BUTTON + base + offset + modifier
  }

  /**
   * Frees the mid-end handle and detaches from [hooks]. The engine thread does it, as a `midend *`
   * must only ever be freed from the thread that owns the instance, after everything already queued
   * there. It is not waited for: this is called from `onDestroy`, and that queue can hold a
   * generation that takes many seconds.
   *
   * Does nothing further if the engine has already been closed, which is routine rather than
   * exceptional: the shared engine is recycled when the UI is hidden, so by the time the owner is
   * destroyed there may be no thread left to do it, and the instance is garbage along with its
   * mid-end. The same goes for one that closes before it gets here.
   */
  override fun close() {
    _animating.value = false
    detachSurface()
    engineThread.scope.launch {
      freed = true
      hasGame = false
      if (hooks.drawingSink === sink) {
        hooks.drawingSink = null
        hooks.onActivateTimer = null
        hooks.onDeactivateTimer = null
        hooks.onIdsChanged = null
      }
      try {
        midend.midendFree(me)
      } catch (e: RuntimeException) {
        // Nobody is left to recover, and nothing here is worth the process. If the engine really is
        // broken, the next session to use it finds out and replaces it.
        Log.e(LOG_TAG, "Freeing a ${game.name} session failed", e)
      }
    }
  }
}
