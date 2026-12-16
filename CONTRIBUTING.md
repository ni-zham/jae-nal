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
gradle :app:assembleDebug     # or ./gradlew once the wrapper is generated
```

## Conventions

- **Rust**: `rustfmt` defaults, `#![forbid(unsafe_op_in_unsafe_fn)]`-style
  discipline, unsafe blocks only for libc calls, each with a comment that says
  which invariant makes it sound.
- **Kotlin**: public composables take a `modifier` first-ish and default every
  callback, so previews stay easy.
- **Commits**: imperative subject, one logical change, body explains the *why*.
- **Snapshot format**: any change to the `int[]` layout is a breaking change for
  both sides. Update `TerminalSnapshot.parse`, `bytes(Screen::export)` and the
  README table in the same commit.

## Testing the parser

Behavioural tests live in `rust/src/vt.rs` under `#[cfg(test)]`. Add a test with
every escape-sequence fix; they run on the host without the Android SDK.

## Scope

Small, well-tested increments beat large rewrites. If you want to add a feature
from the roadmap, open an issue first so the snapshot and JNI surface stay
coherent.
