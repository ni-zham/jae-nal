# Contributing

Thanks for taking a look. This is a small codebase with a hard boundary, so a
few rules keep it reviewable.

## Layout

- `rust/` is the whole terminal engine: PTY, VT parser, screen model, JNI glue.
- `android/` is a thin UI: it renders snapshots and forwards input. No escape
  sequence parsing is allowed in Kotlin.

If a change needs to know about VT behaviour, it belongs in `rust/src/vt.rs`, not
in the renderer.

## Local checks

Run these before opening a PR; CI runs the same thing.

```bash
cd rust
cargo fmt --all
cargo clippy --all-targets -- -D warnings
cargo test

cd ../android
gradle :app:testDebugUnitTest # JVM tests: snapshot decoder, selection model
gradle :app:assembleDebug     # or ./gradlew once the wrapper is generated
gradle :app:connectedDebugAndroidTest  # Compose tests, needs a device
```

## Conventions

- **Rust**: `rustfmt` defaults, `#![forbid(unsafe_op_in_unsafe_fn)]`-style
  discipline, unsafe blocks only for libc calls, each with a comment that says
  which invariant makes it sound.
- **Kotlin**: public composables take a `modifier` first-ish and default every
  callback, so previews stay easy.
- **Commits**: imperative subject, one logical change, body explains the *why*.
- **Scripts stay executable**: `rust/build-android.sh` is run by CI and by
  `preBuild`, so keep its mode at `100755`. The GitHub API drops the bit, which
  is why it is set with `git update-index --chmod=+x` rather than by a re-upload.
- **Snapshot format**: any change to the `int[]` layout is a breaking change for
  both sides. Update `Screen::export` in `rust/src/vt.rs`,
  `TerminalSnapshot.parse`, `docs/ARCHITECTURE.md` and the README table in the
  same commit.

## Testing

Two automated layers run on the host; a third needs a device:

- `rust/src/vt.rs` under `#[cfg(test)]`: the parser, colours, scrollback,
  alternate screen, wide and zero-width cells, mouse encoding, DSR replies,
  origin mode, `OSC 8` interning and export, `OSC 52`, titles and mode flags
  (38 tests).
- `android/app/src/test`: the snapshot decoder, the hyperlink scheme allowlist,
  text extraction, the selection model and the tab index arithmetic
  (`TabLayout`), which are pure Kotlin, so `gradle :app:testDebugUnitTest` needs
  no device or `.so` (31 tests).
- `android/app/src/androidTest`: Compose tests for the tab strip and for the
  gesture loop, on a device or emulator. The long-press case sleeps on the wall
  clock, because the gesture loop's timer is real time, not the test frame clock.

Add a test with every escape-sequence or snapshot change. The snapshot is format
version 2: 14 header words (`SNAPSHOT_HEADER` in `rust/src/vt.rs`), then
`SNAPSHOT_CELL` (5) words per cell, then the hyperlink table. A change there has
to bump `SNAPSHOT_FORMAT_VERSION` **and** `FORMAT_VERSION` in
`TerminalSnapshot.kt`, update `export()`, `parse`, both docs and the tests in one
commit. The version check is deliberate: an app and a `.so` from different
commits then fail at `parse` instead of painting garbage into the grid.

The pieces that cannot be tested cheaply are manual, so check these on a device
before opening a PR that touches gestures, the service or the PTY:

| Check | Expected |
| --- | --- |
| `ls --color` in a wide terminal | colours, no wrapping artefacts |
| Drag up in `ls -la` output | scrollback moves, chip shows the line count |
| Release a fast drag | fling continues and settles, cursor chip hides at the bottom |
| Long press, drag, `Copy` | exactly the highlighted cells land in the clipboard |
| `vim`, arrows | cursor moves, no `[A` printed |
| `vim`, `i`, paste multiline | text inserted as one block, no auto-indent mess |
| `htop`, tap on a menu item | item activates |
| `htop`, drag on the list | selection follows the finger, scrollback does not move |
| `printf '\a'` | one vibration |
| `printf '\033[6n'` then `cat -v` | the answer `^[[<row>;<col>R` appears |
| `printf '中文 😀\n'` | one glyph per character, no `?`, no half cell at the margin |
| `printf '\033]52;c;%s\007' "$(printf hello | base64)"` | `hello` lands in the clipboard |
| Double tap a path, triple tap a line | word and line selected with handles visible |
| `+` twice, then run `sleep 5` in one tab | the other tab stays responsive, switching back shows the finished command |
| Close the active tab with `×` | neighbour becomes active, its scrollback is intact |
| Close the last tab | a fresh shell opens instead of an empty screen |
| Leave a tab in `vim` and come back | the screen is exactly as it was, no repaint gap |
| Home button, wait a minute, return | tabs, scrollback and running commands are still there |
| Swipe the app off the recents list, reopen from the notification | the same shells, same scrollback |
| Notification `Close all` | every tab closes, service notification disappears |
| `printf '\033]8;;https://example.com\007x\033]8;;\007\n'` then tap the `x` | browser opens example.com |
| Same with `javascript:alert(1)` | no dialog, no browser, the text stays plain |
| `printf '\033]8;;https://a.example\007y\033]8;;\007\n'` inside `htop` | tap clicks the row instead of opening the link |
| Settings, pick another font family | grid reflows, every row stays aligned |
| Settings, enable the bell, `printf '\a'` | vibration plus one short beep |
| Rotate during scrollback | grid reflows, no crash, shell keeps running |
| TalkBack on, focus the grid | column and row count announced |
| Switch the device language to Indonesian | every label changes, none stays English |

## Scope

Small, well-tested increments beat large rewrites. If you want to add a feature
from the roadmap, open an issue first so the snapshot and JNI surface stay
coherent.
