# Thin wrappers around the two toolchains. Nothing here hides a failure.
SHELL := /bin/bash

.PHONY: help rust-fmt rust-lint rust-test rust-apk rust-libs apk aab clean

help:
	@echo "rust-fmt   format the Rust core"
	@echo "rust-lint  clippy with warnings as errors"
	@echo "rust-test  unit tests for the VT parser and PTY layer"
	@echo "rust-libs  cross-compile libjaenal_core.so for every ABI"
	@echo "apk        build the debug APK (needs rust-libs first)"
	@echo "aab        build a release bundle (needs signing, see keystore.properties.example)"
	@echo "clean      remove build outputs"

rust-fmt:
	cd rust && cargo fmt --all

rust-lint:
	cd rust && cargo clippy --all-targets -- -D warnings

rust-test:
	cd rust && cargo test --all-targets

rust-libs:
	cd rust && ./build-android.sh

apk: rust-libs
	cd android && gradle :app:assembleDebug

aab: rust-libs
	cd android && gradle :app:bundleRelease

clean:
	cd rust && cargo clean
	cd android && gradle clean
