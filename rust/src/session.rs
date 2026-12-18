//! Session registry: one PTY + one screen model per terminal.

use std::collections::HashMap;
use std::ffi::CString;
use std::sync::atomic::{AtomicBool, AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use crate::pty::{read_fd, Pty};
use crate::vt::Screen;

pub struct Session {
    pub id: i64,
    pub master_fd: i32,
    pub pty: Mutex<Pty>,
    pub screen: Mutex<Screen>,
    dirty: AtomicBool,
    alive: AtomicBool,
}

static SESSIONS: OnceLock<Mutex<HashMap<i64, Arc<Session>>>> = OnceLock::new();
static NEXT_ID: AtomicI64 = AtomicI64::new(1);

fn registry() -> &'static Mutex<HashMap<i64, Arc<Session>>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}

pub fn start(shell: &str, home: &str, cols: u16, rows: u16) -> Result<i64, String> {
    let shell = if shell.is_empty() {
        "/system/bin/sh".to_string()
    } else {
        shell.to_string()
    };
    let home = if home.is_empty() {
        "/".to_string()
    } else {
        home.to_string()
    };

    let env = vec![
        ("TERM".to_string(), "xterm-256color".to_string()),
        ("COLORTERM".to_string(), "truecolor".to_string()),
        ("HOME".to_string(), home.clone()),
        ("PWD".to_string(), home.clone()),
        ("TMPDIR".to_string(), format!("{home}/tmp")),
        ("SHELL".to_string(), shell.clone()),
        (
            "PATH".to_string(),
            "/system/bin:/system/xbin:/product/bin:/vendor/bin".to_string(),
        ),
        ("LANG".to_string(), "C.UTF-8".to_string()),
    ];

    let cwd = CString::new(home.as_str()).map_err(|e| e.to_string())?;
    let argv = vec![shell.clone(), "-i".to_string()];

    let pty = Pty::spawn(&argv, &env, &cwd, cols, rows).map_err(|e| e.to_string())?;
    let master_fd = pty.raw_fd();

    let id = NEXT_ID.fetch_add(1, Ordering::SeqCst);
    let session = Arc::new(Session {
        id,
        master_fd,
        pty: Mutex::new(pty),
        screen: Mutex::new(Screen::new(cols as usize, rows as usize)),
        dirty: AtomicBool::new(true),
        alive: AtomicBool::new(true),
    });

    registry().lock().unwrap().insert(id, Arc::clone(&session));

    // Reader thread: drains the pty forever and feeds the screen model.
    std::thread::Builder::new()
        .name(format!("pty-{id}"))
        .spawn(move || {
            let mut buf = [0u8; 8192];
            loop {
                match read_fd(session.master_fd, &mut buf) {
                    Ok(0) => {
                        session.alive.store(false, Ordering::SeqCst);
                        session.dirty.store(true, Ordering::SeqCst);
                        break;
                    }
                    Ok(n) => {
                        let replies = {
                            let mut screen = session.screen.lock().unwrap();
                            screen.feed(&buf[..n]);
                            // DSR answers are produced while parsing, so they
                            // leave on the reader thread that owns the byte order.
                            screen.take_replies()
                        };
                        if !replies.is_empty() {
                            let mut pty = session.pty.lock().unwrap();
                            let _ = pty.write_all(&replies);
                        }
                        session.dirty.store(true, Ordering::SeqCst);
                    }
                    Err(_) => {
                        session.alive.store(false, Ordering::SeqCst);
                        session.dirty.store(true, Ordering::SeqCst);
                        break;
                    }
                }
            }
        })
        .map_err(|e| e.to_string())?;

    Ok(id)
}

pub fn get(id: i64) -> Option<Arc<Session>> {
    registry().lock().unwrap().get(&id).cloned()
}

pub fn write(id: i64, data: &[u8]) -> Result<(), String> {
    let session = get(id).ok_or_else(|| "no such session".to_string())?;
    {
        // Typing always returns the viewport to the live screen.
        let mut screen = session.screen.lock().unwrap();
        screen.scroll_to_bottom();
    }
    session.dirty.store(true, Ordering::SeqCst);
    let mut pty = session.pty.lock().unwrap();
    pty.write_all(data).map_err(|e| e.to_string())
}

/// Moves the viewport through scrollback. Positive goes back in time.
pub fn scroll(id: i64, lines: i32) {
    if let Some(session) = get(id) {
        {
            let mut screen = session.screen.lock().unwrap();
            screen.scroll_by(lines);
        }
        session.dirty.store(true, Ordering::SeqCst);
    }
}

/// Forwards a pointer event to the child. Without mouse reporting enabled,
/// wheel events degrade to arrow keys, which is what terminals usually do.
pub fn mouse(id: i64, kind: i32, col: i32, row: i32) {
    let session = match get(id) {
        Some(session) => session,
        None => return,
    };
    let (encoded, app_cursor) = {
        let screen = session.screen.lock().unwrap();
        (
            screen.encode_mouse(kind as u8, col.max(0) as usize, row.max(0) as usize),
            screen.app_cursor(),
        )
    };
    let payload = match encoded {
        Some(bytes) => bytes,
        None => match kind {
            // Wheel fallback in a full-screen app has to honour DECCKM, or
            // `less`/`vim` see the wrong key codes.
            2 => {
                if app_cursor {
                    b"\x1bOA".to_vec()
                } else {
                    b"\x1b[A".to_vec()
                }
            }
            3 => {
                if app_cursor {
                    b"\x1bOB".to_vec()
                } else {
                    b"\x1b[B".to_vec()
                }
            }
            _ => return,
        },
    };
    {
        let mut pty = session.pty.lock().unwrap();
        let _ = pty.write_all(&payload);
    }
    session.dirty.store(true, Ordering::SeqCst);
}

/// Text the child wrote with OSC 52, empty when it never did.
pub fn clipboard(id: i64) -> String {
    match get(id) {
        Some(session) => {
            let screen = session.screen.lock().unwrap();
            screen.clipboard().to_string()
        }
        None => String::new(),
    }
}

/// Window title last set through OSC 0 or OSC 2.
pub fn title(id: i64) -> String {
    match get(id) {
        Some(session) => {
            let screen = session.screen.lock().unwrap();
            screen.title().to_string()
        }
        None => String::new(),
    }
}

pub fn bell_count(id: i64) -> i32 {
    match get(id) {
        Some(session) => {
            let screen = session.screen.lock().unwrap();
            screen.bell_count() as i32
        }
        None => -1,
    }
}

pub fn clear_history(id: i64) {
    if let Some(session) = get(id) {
        {
            let mut screen = session.screen.lock().unwrap();
            screen.clear_history();
        }
        session.dirty.store(true, Ordering::SeqCst);
    }
}

/// Jumps back to the live screen.
pub fn scroll_to_bottom(id: i64) {
    if let Some(session) = get(id) {
        {
            let mut screen = session.screen.lock().unwrap();
            screen.scroll_to_bottom();
        }
        session.dirty.store(true, Ordering::SeqCst);
    }
}

pub fn resize(id: i64, cols: u16, rows: u16) {
    if let Some(session) = get(id) {
        {
            let mut screen = session.screen.lock().unwrap();
            screen.resize(cols as usize, rows as usize);
        }
        {
            let mut pty = session.pty.lock().unwrap();
            let _ = pty.resize(cols, rows);
        }
        session.dirty.store(true, Ordering::SeqCst);
    }
}

/// Returns 1 when the screen changed, 0 when nothing changed, -2 when the
/// session id is unknown.
pub fn poll(id: i64) -> i32 {
    match get(id) {
        None => -2,
        Some(session) => {
            if session.dirty.swap(false, Ordering::SeqCst) {
                1
            } else {
                0
            }
        }
    }
}

pub fn is_alive(id: i64) -> bool {
    get(id)
        .map(|s| s.alive.load(Ordering::SeqCst))
        .unwrap_or(false)
}

pub fn stop(id: i64) {
    let session = registry().lock().unwrap().remove(&id);
    if let Some(session) = session {
        session.alive.store(false, Ordering::SeqCst);
        // Closing the master fd wakes the reader thread out of read().
        let mut pty = session.pty.lock().unwrap();
        pty.terminate();
    }
}
