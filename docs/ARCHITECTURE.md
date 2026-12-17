# Architecture

jae-nal is three layers with one boundary each. Everything that could be slow
lives in Rust, everything that must be pretty lives in Compose, and the seam
between them is a single `IntArray`.

```
Compose UI  (Kotlin)   MainActivity, TerminalScreen, TabStrip, TerminalKeyBar
     |                  SessionRegistry, SessionService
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
| Compose main | snapshot, selection, title, bell, tab list | never calls JNI directly |
| `Dispatchers.Default` poll loop | `nativePoll` / `nativeSnapshot` for the visible session | 16 ms frame budget, one loop for the whole app |
| `ptyDispatcher` (IO, parallelism 1) | `nativeWrite`, `nativeScroll`, `nativeMouse`, resize | serialised so keystrokes keep order |
| Reader thread (Rust) | PTY master read | feeds the screen model, answers `CSI 6n` and mouse-mode queries directly, flips `dirty` |

`nativePoll` returns `0` when nothing changed, `1` when the grid changed and
`-2` when the child is gone. The UI only copies the grid out on `1`, and the
title and clipboard strings only cross JNI when their version counters move.

Replies to the child (`CSI 6n`, mouse reports) never touch the UI thread: the
reader thread that already parses the bytes drains the screen's pending reply
buffer back into the PTY master, which keeps ordering correct by construction.

## Sessions and tabs

A session is a native id: `session::start` returns it, every other call takes it
as the first argument, and the Rust registry owns the PTY and the screen model.
That is why tabs are a UI concept only.

| Layer | What a tab means |
| --- | --- |
| Compose | `TerminalTab(id, title, exited)` in `SessionRegistry.tabs`, plus an active index |
| ViewModel | one poll loop at a time, retargeted on switch; hidden sessions are not polled |
| Service | `SessionService` keeps the process alive and shows the tab count |
| Rust | one registry entry, one reader thread, one `Screen`, one `Pty` per id |

A hidden tab costs nothing: its reader thread keeps feeding the screen model, so
its scrollback and cursor are current when the UI comes back. Switching sets a
`needFreshFrame` flag, because `nativePoll` may legitimately answer "unchanged"
for a session nobody has looked at, and the renderer still needs a grid.

Closing a tab stops its session, drops its selection and moves the active index
to the neighbour. Closing the last tab opens a fresh one, so the app never sits
on an empty screen.

## Surviving the background

The tab list lives in `SessionRegistry`, an object with no Activity in it, and
`TerminalViewModel` only borrows it. That is what makes a detach cheap:

1. `MainActivity` starts the foreground service on `ON_STOP` and drops it on
   `ON_START`, so the notification only exists while the app is away. Tab
   changes call `SessionService.sync(context)`, which refreshes the count when
   the service is running and stops it when the last session closes.
2. While the service is up the process is not a cached process any more, so
   Android does not kill it to reclaim memory.
3. When the Activity is recreated (rotation, back, return from recents) the
   ViewModel's `init` finds the registry non-empty, adopts the active session and
   resumes polling. `needFreshFrame` forces one snapshot, because `nativePoll`
   may still answer "unchanged" for a session nobody was looking at.
4. `onCleared` stops the poll loop and deliberately leaves the sessions alone.
   Typing into a shell that outlived the UI is fine; killing it is not.

`onTaskRemoved` is intentionally empty: swiping the app off the recents list
keeps the shells, and the notification is the way back. Nothing is serialized,
so a killed process or a reboot still starts with a single fresh shell, which is
documented as a gap rather than hidden.

The service declares `foregroundServiceType="specialUse"` with a subtype, because
Android 14+ refuses an untyped foreground service and a terminal has no better
fit. Android 13+ also needs `POST_NOTIFICATIONS` to show the ongoing
notification, so `MainActivity` asks once on first launch.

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
| 12 | format version, `2` today; the decoder refuses anything else |
| 13 | number of entries in the hyperlink table |
| 14+ | 5 ints per cell: codepoint, fg, bg, attr, link id, row major |
| tail | hyperlink table: `linkCount` entries of `(utf16 length, units...)` |

Cells already account for the scroll offset, so the renderer draws whatever it
receives. `TerminalSnapshot.parse` rejects arrays that are shorter than the
declared grid, which is what keeps a torn snapshot from crashing the UI.

The link ids are 1-based so that 0 can mean "plain text", and the table is a
tail rather than a fixed block so a screen with no links costs two ints instead
of sixty-four strings on every frame. The Rust side interns targets (the same
URI printed twice reuses one id), caps the table at 64 entries and drops targets
longer than 512 bytes; past either limit the text still prints, just without a
link. Kotlin turns the ids back into strings once per parse, then `tap` asks
`TerminalLinks` whether the scheme may be opened at all.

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

* `rust/src/vt.rs` holds 38 tests: parser, colours, scrollback, alternate
  screen, wide and zero-width cells, mouse encoding (press, drag, hover, SGR and
  legacy), DSR replies, origin mode, `OSC 8` interning and table export,
  `OSC 52`, titles and mode flags. `cargo test` needs no Android anything.
* `android/app/src/androidTest` holds Compose tests for the tab strip and for the
  gesture loop (tap, drag, pinch, long press). They need a device or an emulator
  (`connectedDebugAndroidTest`), so CI does not run them.
* `android/app/src/test` holds 31 JVM tests for the snapshot decoder, hyperlink
  filtering, the text extraction (including wide cells and astral codepoints),
  the selection model and the tab index arithmetic, which are pure Kotlin.
  `gradle :app:testDebugUnitTest` runs them on CI without a device.
* Nothing automated covers the PTY or the foreground service; those stay on the
  manual checklist in `CONTRIBUTING.md`.
