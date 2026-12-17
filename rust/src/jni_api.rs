//! JNI surface. Mirrors `com.stlyz.jaenal.NativeTerminal` (Java, static natives).

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jint, jintArray, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use crate::session;
use crate::vt::{SNAPSHOT_CELL, SNAPSHOT_HEADER};

fn read_string(env: &mut JNIEnv<'_>, value: &JString<'_>) -> String {
    env.get_string(value)
        .map(|s| String::from(s))
        .unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeStart<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    cols: jint,
    rows: jint,
    shell: JString<'l>,
    home: JString<'l>,
) -> jlong {
    let shell = read_string(&mut env, &shell);
    let home = read_string(&mut env, &home);
    let cols = cols.clamp(1, 1000) as u16;
    let rows = rows.clamp(1, 1000) as u16;

    match session::start(&shell, &home, cols, rows) {
        Ok(id) => id as jlong,
        Err(err) => {
            let _ = env.throw_new("java/lang/RuntimeException", format!("start failed: {err}"));
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeStop<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) {
    session::stop(id);
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeWrite<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
    data: JByteArray<'l>,
) -> jint {
    let len = match env.get_array_length(&data) {
        Ok(len) => len as usize,
        Err(_) => return -1,
    };
    if len == 0 {
        return 0;
    }
    let mut signed = vec![0i8; len];
    if env.get_byte_array_region(&data, 0, &mut signed).is_err() {
        return -1;
    }
    let bytes: Vec<u8> = signed.into_iter().map(|b| b as u8).collect();

    match session::write(id, &bytes) {
        Ok(()) => 0,
        Err(_) => -1,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeResize<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
    cols: jint,
    rows: jint,
) {
    let cols = cols.clamp(1, 1000) as u16;
    let rows = rows.clamp(1, 1000) as u16;
    session::resize(id, cols, rows);
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeScroll<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
    lines: jint,
) {
    if lines == 0 {
        session::scroll_to_bottom(id);
    } else {
        session::scroll(id, lines);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeMouse<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
    kind: jint,
    col: jint,
    row: jint,
) {
    session::mouse(id, kind, col, row);
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeTitle<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) -> jstring {
    let title = session::title(id as i64);
    match env.new_string(title) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeClipboard<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) -> jstring {
    let text = session::clipboard(id as i64);
    match env.new_string(text) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeBellCount<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) -> jint {
    session::bell_count(id)
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeClearHistory<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) {
    session::clear_history(id);
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativePoll<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) -> jint {
    session::poll(id)
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeIsAlive<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) -> jboolean {
    if session::is_alive(id) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_stlyz_jaenal_NativeTerminal_nativeSnapshot<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    id: jlong,
) -> jintArray {
    let session = match session::get(id) {
        Some(session) => session,
        None => return std::ptr::null_mut(),
    };

    let mut out: Vec<jint> = Vec::new();
    {
        let screen = session.screen.lock().unwrap();
        // Header, one word per cell slot, plus room for the link table.
        let capacity = SNAPSHOT_HEADER + screen.cols * screen.rows * SNAPSHOT_CELL + 256;
        out.reserve(capacity);
        screen.export(&mut out);
    }

    let len = out.len() as jint;
    match env.new_int_array(len) {
        Ok(array) => match env.set_int_array_region(&array, 0, &out) {
            Ok(()) => array.into_raw(),
            Err(_) => std::ptr::null_mut(),
        },
        Err(_) => std::ptr::null_mut(),
    }
}
