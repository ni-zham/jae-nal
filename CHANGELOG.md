# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project aims at
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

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

### Changed

- Snapshot header is now 7 ints (adds scroll offset and history length).

## [0.2.0]

### Added

- Scrollback ring buffer (2000 lines) with drag-to-scroll and a "jump to live"
  chip; typing snaps back to the live screen.
- Alternate screen for `?47`, `?1002`, `?1047`, `?1049`, so `vim`, `less` and
  `htop` restore the shell when they exit without polluting scrollback.

## [0.1.0]

### Added

- Rust core: PTY (`openpty` + `fork` + `execve`), VT screen model, SGR colours
  (16 / 256 / truecolor), CSI cursor and erase handling, UTF-8 decoding.
- JNI bridge and Compose renderer (one `drawText` per style run).
- Key bar (Esc, Tab, Ctrl, arrows, symbols), hidden IME field, hardware keys.
