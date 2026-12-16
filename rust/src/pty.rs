//! PTY allocation and child process spawning.
//!
//! Android restriction: an app process can fork/exec binaries that it is
//! allowed to execute. `/system/bin/sh` is always available and requires no
//! root, so it is the default shell. Bundling a full userland (what Termux
//! does) is out of scope for now.

use std::ffi::{CString, CStr};
use std::io::{Error, ErrorKind};
use std::os::unix::io::RawFd;

pub struct Pty {
    master: RawFd,
    pid: libc::pid_t,
    closed: bool,
}

impl Pty {
    /// Spawn `argv[0]` with `argv` inside a new PTY session.
    pub fn spawn(
        argv: &[String],
        env: &[(String, String)],
        cwd: &CStr,
        cols: u16,
        rows: u16,
    ) -> Result<Pty, Error> {
        if argv.is_empty() {
            return Err(Error::new(ErrorKind::InvalidInput, "empty argv"));
        }

        let c_argv: Vec<CString> = argv
            .iter()
            .map(|a| CString::new(a.as_str()).unwrap_or_else(|_| CString::new("").unwrap()))
            .collect();
        let c_env: Vec<CString> = env
            .iter()
            .filter_map(|(k, v)| CString::new(format!("{k}={v}")).ok())
            .collect();

        let mut master: RawFd = -1;
        let mut slave: RawFd = -1;
        let mut ws = libc::winsize {
            ws_row: rows,
            ws_col: cols,
            ws_xpixel: 0,
            ws_ypixel: 0,
        };

        // A null termios pointer leaves the kernel/pty defaults in place,
        // which is what an interactive shell expects (ICRNL, ONLCR, ISIG,
        // ECHO, ECHOE ... are all on by default for a fresh pty).
        let name: *mut libc::c_char = std::ptr::null_mut();
        let termp: *mut libc::termios = std::ptr::null_mut();
        let winp: *mut libc::winsize = &mut ws;
        let rc = unsafe { libc::openpty(&mut master, &mut slave, name, termp, winp) };
        if rc != 0 {
            return Err(Error::last_os_error());
        }

        let pid = unsafe { libc::fork() };
        if pid < 0 {
            let err = Error::last_os_error();
            unsafe {
                libc::close(master);
                libc::close(slave);
            }
            return Err(err);
        }

        if pid == 0 {
            // ---- child ----
            unsafe {
                libc::setsid();
                libc::ioctl(slave, libc::TIOCSCTTY as _, 0 as libc::c_int);
                libc::dup2(slave, 0);
                libc::dup2(slave, 1);
                libc::dup2(slave, 2);
                if slave > 2 {
                    libc::close(slave);
                }
                if master > 2 {
                    libc::close(master);
                }
                libc::chdir(cwd.as_ptr());

                let mut argv_ptrs: Vec<*const libc::c_char> =
                    c_argv.iter().map(|c| c.as_ptr()).collect();
                argv_ptrs.push(std::ptr::null());
                let mut env_ptrs: Vec<*const libc::c_char> =
                    c_env.iter().map(|c| c.as_ptr()).collect();
                env_ptrs.push(std::ptr::null());

                libc::execve(c_argv[0].as_ptr(), argv_ptrs.as_ptr(), env_ptrs.as_ptr());
                // exec failed
                libc::_exit(127);
            }
        }

        // ---- parent ----
        unsafe {
            libc::close(slave);
        }
        Ok(Pty {
            master,
            pid,
            closed: false,
        })
    }

    #[allow(dead_code)]
    pub fn read(&mut self, buf: &mut [u8]) -> Result<usize, Error> {
        loop {
            let n = unsafe {
                libc::read(
                    self.master,
                    buf.as_mut_ptr() as *mut libc::c_void,
                    buf.len(),
                )
            };
            if n < 0 {
                let err = Error::last_os_error();
                match err.kind() {
                    ErrorKind::Interrupted => continue,
                    _ => return Err(err),
                }
            }
            return Ok(n as usize);
        }
    }

    pub fn write_all(&mut self, mut data: &[u8]) -> Result<(), Error> {
        while !data.is_empty() {
            let n = unsafe {
                libc::write(
                    self.master,
                    data.as_ptr() as *const libc::c_void,
                    data.len(),
                )
            };
            if n < 0 {
                let err = Error::last_os_error();
                match err.kind() {
                    ErrorKind::Interrupted => continue,
                    ErrorKind::WouldBlock => {
                        std::thread::sleep(std::time::Duration::from_millis(2));
                        continue;
                    }
                    _ => return Err(err),
                }
            }
            data = &data[n as usize..];
        }
        Ok(())
    }

    pub fn resize(&mut self, cols: u16, rows: u16) -> Result<(), Error> {
        let ws = libc::winsize {
            ws_row: rows,
            ws_col: cols,
            ws_xpixel: 0,
            ws_ypixel: 0,
        };
        let arg: *const libc::winsize = &ws;
        let rc = unsafe { libc::ioctl(self.master, libc::TIOCSWINSZ as _, arg) };
        if rc != 0 {
            return Err(Error::last_os_error());
        }
        // TIOCSWINSZ already notifies the foreground process group with
        // SIGWINCH; an explicit kill keeps stubborn children in sync.
        unsafe {
            libc::kill(self.pid, libc::SIGWINCH);
        }
        Ok(())
    }

    #[allow(dead_code)]
    pub fn pid(&self) -> libc::pid_t {
        self.pid
    }

    pub fn raw_fd(&self) -> RawFd {
        self.master
    }

    /// Hang up the child and release the master fd. Safe to call once.
    pub fn terminate(&mut self) {
        if self.closed {
            return;
        }
        self.closed = true;
        unsafe {
            libc::kill(self.pid, libc::SIGHUP);
            let mut status: libc::c_int = 0;
            libc::waitpid(self.pid, &mut status, libc::WNOHANG);
            libc::close(self.master);
        }
    }
}

impl Drop for Pty {
    fn drop(&mut self) {
        if self.closed {
            return;
        }
        self.closed = true;
        unsafe {
            libc::kill(self.pid, libc::SIGHUP);
            libc::close(self.master);
            let mut status: libc::c_int = 0;
            libc::waitpid(self.pid, &mut status, libc::WNOHANG);
        }
    }
}

/// Read from a raw fd. Used by the reader thread so it never holds the pty
/// mutex while blocking.
pub fn read_fd(fd: RawFd, buf: &mut [u8]) -> Result<usize, Error> {
    loop {
        let n = unsafe { libc::read(fd, buf.as_mut_ptr() as *mut libc::c_void, buf.len()) };
        if n < 0 {
            let err = Error::last_os_error();
            if err.kind() == ErrorKind::Interrupted {
                continue;
            }
            return Err(err);
        }
        return Ok(n as usize);
    }
}
