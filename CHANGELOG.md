# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project aims at
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- `OSC 8` hyperlinks: linked cells are underlined, and a tap opens them in the
  browser or mail app. Targets are interned per screen, capped at 64 entries and
  512 bytes, and filtered through a scheme allowlist (`http`, `https`, `mailto`),
  so `javascript:`, `file:`, `intent:` and `data:` links stay plain text.
- Detach: a foreground service keeps the process (and every shell) alive while
  the app is in the background, with an ongoing notification showing the tab
  count, opening the app on tap and a `Close all` action. The service starts on
  `ON_STOP` and stops on `ON_START`, so the notification is absent while the
  terminal is on screen. Sessions still do not
  survive process death or a reboot.
- Font family picker: installed families are probed with the platform text stack
  and only the ones that measure as monospace are offered, so a proportional
  family can never break the cell grid.
- Optional audible bell, off by default, using the platform tone generator.
- Launcher and notification icon.
- Instrumented tests for the gesture loop: tap, vertical drag, pinch and long
  press, plus a first-run notification permission request.
- Play listing text under `fastlane/metadata/android/en-US`.
- The snapshot gained a format version and a hyperlink table, so a decoder and a
  `.so` from different commits fail loudly instead of rendering garbage.
- Multiple sessions: a tab strip above the terminal, one PTY per tab, `+` for a
  new shell and `×` to close one. Each tab keeps its own scrollback, cursor
  position, title and selection, and a hidden tab keeps running because the core
  parses regardless of who is looking.
- Compose instrumentation tests for the tab strip
  (`gradle :app:connectedDebugAndroidTest`).
- Device status report: `CSI 5n` answers `ESC [ 0 n`, `CSI 6n` answers with the
  real cursor position (`ESC [ row ; col R`), so editors and progress bars stop
  guessing where the cursor is.
- Origin mode (`?6`): cursor addressing and vertical position absolute are
  relative to the scroll region while the mode is set.
- Mouse motion reporting: drags become motion events for `?1002` and hover moves
  for `?1003`, encoded as SGR (`?1006`) or classic X10 bytes. Dragging inside an
  app that asked for motion no longer scrolls the scrollback.
- Wide characters and emoji: CJK ideographs and most emoji occupy two cells, an
  East Asian width table decides, and a wide glyph that would not fit at the
  right margin wraps instead of being split. Zero-width marks are dropped, astral
  codepoints survive the JNI round trip as single codepoints.
- `OSC 52` clipboard: a program can put text on the system clipboard; read
  requests are ignored so a program cannot exfiltrate the clipboard.
- Selection handles drawn at both ends of the selection.
- Double tap selects a word (paths and identifiers included), triple tap selects
  the line.
- Localisation: every string moved into resources, with an Indonesian
  translation, and TalkBack descriptions for the grid and the symbol-only buttons.
- Release version stamping: `-PversionCode` / `-PversionName` override the
  manifest values, and the release workflow derives them from the commit count
  and the tag.
- Application cursor keys (`?1` / `DECCKM`): arrows follow the mode the child
  asked for, in the key bar and on hardware keyboards.
- Bracketed paste (`?2004`) for clipboard input.
- Window title from `OSC 0` / `OSC 2`, shown in the top bar and only fetched over
  JNI when its version counter changes.
- Fling inertia when a scroll gesture is released.
- Pinch to change the font size.
- Long-press selection over the grid, with Copy / Select all / Cancel.
- Paste from the clipboard via the top bar, plus a Ctrl modifier for the IME.
- Mouse reporting (`?1000`, `?1002`, `?1003`, `?1006`) so taps drive `htop`
  and `mc`; taps outside mouse mode still focus the keyboard.
- Haptic feedback on `BEL`.
- Font size setting (8-22 sp) persisted across launches, with `-`/`+` in the top
  bar and a slider in Settings.
- "Clear scrollback" action.
- Guarded `System.loadLibrary`: a missing or ABI-mismatched `.so` shows an
  explanation instead of crashing.
- CI: `cargo fmt` / `clippy` / `test` plus a debug APK build and artifact upload.
- R8 configuration that keeps JNI entry points.
- Opt-in release signing via `android/keystore.properties` or `JAENAL_*`
  environment variables; secrets never live in the repo.
- `.github/workflows/release.yml`: tag push builds a signed APK and AAB and
  attaches them to the GitHub release.
- `Makefile` shortcuts and project docs: LICENSE (MIT), CONTRIBUTING, SECURITY,
  ARCHITECTURE, PROTOCOL, issue templates and a code of conduct.

### Changed

- Snapshot header is now 12 ints: scroll offset, history length, `DECCKM`,
  bracketed paste, title version, mouse flags and clipboard version.
- The renderer builds one string per style run from codepoints, so a split
  surrogate pair can no longer show up as `?`.
- No literal user-facing strings left in Kotlin: the UI reads resources, which
  also makes a second language a translation file instead of a code change.
- Toolchain pinned to AGP 9.5.3, Gradle 9.6.0, Kotlin 2.4.21 and Compose BOM
  2026.12.00; built-in Kotlin support replaces the `kotlin-android` plugin.
- Lint aborts debug builds on error; release builds are minified and shrunk.

### Fixed

- A wide glyph at the last column could push the cursor onto a phantom cell and
  leave the neighbouring cell with a stale codepoint.
- Replies the child waits for no longer sit in a buffer: the reader thread drains
  them straight back into the PTY.

## [0.2.0]

### Added

- Scrollback ring buffer (2000 lines) with drag-to-scroll and a "jump to live"
  chip; typing snaps back to the live screen.
- Alternate screen for `?47`, `?1047`, `?1049`, so `vim`, `less` and
  `htop` restore the shell when they exit without polluting scrollback.

## [0.1.0]

### Added

- Rust core: PTY (`openpty` + `fork` + `execve`), VT screen model, SGR colours
  (16 / 256 / truecolor), CSI cursor and erase handling, UTF-8 decoding.
- JNI bridge and Compose renderer (one `drawText` per style run).
- Key bar (Esc, Tab, Ctrl, arrows, symbols), hidden IME field, hardware keys.
