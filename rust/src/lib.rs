//! jae-nal core: PTY + VT screen model, exposed to Kotlin over JNI.
//!
//! The Android UI only ever asks two questions:
//!   * has the screen changed?  (`nativePoll`)
//!   * give me the current grid (`nativeSnapshot`)

mod jni_api;
pub mod pty;
pub mod session;
pub mod vt;
