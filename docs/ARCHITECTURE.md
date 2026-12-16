# Architecture

jae-nal is three layers with one boundary each. Everything that could be slow
lives in Rust, everything that must be pretty lives in Compose, and the seam
between them is a single `IntArray`.

```
Compose UI  (Kotlin)   MainActivity, TerminalScreen, TerminalKeyBar, SettingsDialog
     |                  gesture arbitration, drawing, clipboard, IME
     v
JNI bridge  (Java)     NativeTerminal: 13 static natives, guarded loadLibrary
     |
     v
Core  (Rust)           jni_api -> session -> { pty, vt }
                        PTY I/O, screen model, escape parsing
```

## Why the split

* The VT parser is a state machine over bytes with a fixed-size grid. In Rust it
  is a few hundred lines and runs 60 times a second without allocating.
* The UI needs Compose's text stack (`android.graphics.Paint`) for hinting and
  fallback fonts, which is only available from the platform.
* Keeping the boundary at "give me the grid" means the renderer never asks
  questions the core cannot answer atomically.

## Threading

| Thread | Owns | Notes |
| --- | --- | --- |
| Compose main | snapshot, selection, title, bell state | never calls JNI directly |
| `Dispatchers.Default` poll loop | `nativePoll` / `nativeSnapshot` | 16 ms frame budget |
| `ptyDispatcher` (IO, parallelism 1) | `nativeWrite`, `nativeScroll`, `nativeMouse`, resize | serialised so keystrokes keep order |
| Reader thread (Rust) | PTY master read | feeds the screen model, answers `CSI 6n` and mouse-mode queries directly, flips `dirty` |

`nativePoll` returns `0` when nothing changed, `1` when the grid changed and
`-2` when the child is gone. The UI only copies the grid out on `1`, and the
title and clipboard strings only cross JNI when their version counters move.

Replies to the child (`CSI 6n`, mouse reports) never touch the UI thread: the
reader thread that already parses the bytes drains the screen's pending reply
buffer back into the PTY master, which keeps ordering correct by construction.

## Snapshot contract

`nativeSnapshot` returns a flat `IntArray`:

| Index | Meaning |
| --- | --- |
| 0 | columns |
| 1 | rows |
| 2 | cursor visible (0/1) |
| 3 | cursor column |
| 4 | cursor row |
| 5 | scroll offset (lines back from live) |
| 6 | scrollback length |
| 7 | `DECCKM` application cursor keys (0/1) |
| 8 | bracketed paste `?2004` (0/1) |
| 9 | title version, bumped on every OSC 0/2 change |
| 10 | mouse flags (`?1000`, `?1002`, `?1003`, `?1006`) |
| 11 | clipboard version, bumped on every `OSC 52` set |
| 12+ | 4 ints per cell: codepoint, fg, bg, attr, row major |

Cells already account for the scroll offset, so the renderer draws whatever it
receives. `TerminalSnapshot.parse` rejects arrays that are shorter than the
declared grid, which is what keeps a torn snapshot from crashing the UI.

## Gesture arbitration

`TerminalScreen` resolves gestures by hand instead of stacking detectors, because
a long press must be able to become a selection without losing the drag:

| State | Entered when | Effect |
| --- | --- | --- |
| 0 undecided | finger down | waits for long press or slop |
| 1 scroll | moved past touch slop | drags the scrollback, release may fling |
| 2 select | long press, or drag while a selection exists | extends the cell range |
| 3 zoom | a second finger appears | pinch changes the font size |
| 4 mouse drag | drag while the child enabled `?1002` / `?1003` | forwards motion events, no scrollback |

Consuming the change in states 1, 2 and 4 keeps the gesture from also reaching
the canvas. Fling runs as a separate `LaunchedEffect` so it survives the pointer being
lifted, decaying at 0.92 per 16 ms frame until it is below 0.15 px/ms.

## Testing

* `rust/src/vt.rs` holds 31 tests: parser, colours, scrollback, alternate
  screen, wide and zero-width cells, mouse encoding (press, drag, hover, SGR and
  legacy), DSR replies, origin mode, `OSC 52`, titles and mode flags.
  `cargo test` needs no Android anything.
* `android/app/src/test` holds 15 JVM tests for the snapshot decoder, the text
  extraction (including wide cells and astral codepoints) and the selection
  model, which are pure Kotlin. `gradle :app:testDebugUnitTest` runs them on CI
  without a device.
* Nothing automated covers the Compose gesture loop or the PTY; those are the
  manual checklist in `CONTRIBUTING.md`.
