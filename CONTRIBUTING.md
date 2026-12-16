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
- **Snapshot format**: any change to the `int[]` layout is a breaking change for
  both sides. Update `Screen::export` in `rust/src/vt.rs`,
  `TerminalSnapshot.parse`, `docs/ARCHITECTURE.md` and the README table in the
  same commit.

## Testing

Two automated layers, both host-only:

- `rust/src/vt.rs` under `#[cfg(test)]`: the parser, colours, scrollback,
  alternate screen, wide and zero-width cells, mouse encoding, DSR replies,
  origin mode, `OSC 52`, titles and mode flags (31 tests).
- `android/app/src/test`: the snapshot decoder, text extraction, the selection
  model and the tab index arithmetic (`TabLayout`), which are pure Kotlin, so
  `gradle :app:testDebugUnitTest` needs no device or `.so` (22 tests).

Add a test with every escape-sequence or snapshot change. The snapshot header is
12 ints today; if you add a field, bump `SNAPSHOT_HEADER` in `rust/src/jni_api.rs`,
`HEADER` in `TerminalSnapshot.kt` and both docs in the same commit, otherwise the
decoder rejects the array and the screen stays blank. The pieces that cannot
be tested yet are manual, so check these on a device before opening a PR that
touches gestures or the PTY:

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
| Rotate during scrollback | grid reflows, no crash, shell keeps running |
| TalkBack on, focus the grid | column and row count announced |
| Switch the device language to Indonesian | every label changes, none stays English |

## Scope

Small, well-tested increments beat large rewrites. If you want to add a feature
from the roadmap, open an issue first so the snapshot and JNI surface stay
coherent.
