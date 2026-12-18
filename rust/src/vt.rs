//! VT100/xterm screen model.
//!
//! Scope: enough of the escape-sequence language for an interactive shell
//! (mksh/bash readline, vim, less, htop): scrollback history, alternate
//! screen, SGR colour, cursor control, mouse reporting, OSC 8 hyperlinks.

use std::collections::VecDeque;

pub const DEFAULT_FG: u32 = 0x00D4_D4D4;
pub const DEFAULT_BG: u32 = 0x0010_1014;

pub const ATTR_BOLD: u8 = 1 << 0;
pub const ATTR_DIM: u8 = 1 << 1;
pub const ATTR_ITALIC: u8 = 1 << 2;
pub const ATTR_UNDERLINE: u8 = 1 << 3;
pub const ATTR_REVERSE: u8 = 1 << 4;
/// Second half of a double-width character: drawn as part of the previous cell.
pub const ATTR_WIDE_CONT: u8 = 1 << 5;

/// Columns a codepoint occupies. A small East Asian Width table beats a
/// dependency here: the ranges that matter in a terminal are stable and short.
pub fn char_width(c: char) -> usize {
    let cp = c as u32;
    if cp < 0x20 {
        return 0;
    }
    let combining = (0x0300..=0x036F).contains(&cp)
        || (0x0483..=0x0489).contains(&cp)
        || (0x0591..=0x05BD).contains(&cp)
        || (0x0610..=0x061A).contains(&cp)
        || (0x064B..=0x065F).contains(&cp)
        || (0x0900..=0x0903).contains(&cp)
        || (0x1AB0..=0x1AFF).contains(&cp)
        || (0x1DC0..=0x1DFF).contains(&cp)
        || (0x20D0..=0x20F0).contains(&cp)
        || (0xFE00..=0xFE0F).contains(&cp)
        || (0xFE20..=0xFE2F).contains(&cp)
        || cp == 0x200B
        || cp == 0x200C
        || cp == 0x200D
        || cp == 0xFEFF;
    if combining {
        return 0;
    }
    let wide = (0x1100..=0x115F).contains(&cp)
        || cp == 0x2329
        || cp == 0x232A
        || (0x2E80..=0x303E).contains(&cp)
        || (0x3041..=0x33FF).contains(&cp)
        || (0x3400..=0x4DBF).contains(&cp)
        || (0x4E00..=0x9FFF).contains(&cp)
        || (0xA000..=0xA4CF).contains(&cp)
        || (0xA960..=0xA97F).contains(&cp)
        || (0xAC00..=0xD7A3).contains(&cp)
        || (0xF900..=0xFAFF).contains(&cp)
        || (0xFE10..=0xFE19).contains(&cp)
        || (0xFE30..=0xFE6F).contains(&cp)
        || (0xFF00..=0xFF60).contains(&cp)
        || (0xFFE0..=0xFFE6).contains(&cp)
        || (0x1F300..=0x1F64F).contains(&cp)
        || (0x1F680..=0x1F6FF).contains(&cp)
        || (0x1F900..=0x1F9FF).contains(&cp)
        || (0x20000..=0x3FFFD).contains(&cp);
    if wide {
        2
    } else {
        1
    }
}

/// Mouse reporting is on (`?1000`, `?1002`, `?1003`).
pub const MOUSE_ENABLED: u16 = 1 << 0;
/// SGR extended encoding is on (`?1006`).
pub const MOUSE_SGR: u16 = 1 << 1;
/// Button-event tracking (`?1002`): report motion while a button is held.
pub const MOUSE_DRAG: u16 = 1 << 2;
/// Any-event tracking (`?1003`): report motion with or without a button.
pub const MOUSE_MOVE: u16 = 1 << 3;

/// Longest reply queued for the child (DSR answers); anything bigger is dropped.
const REPLY_LIMIT: usize = 256;

/// Longest OSC payload kept for title parsing; longer ones are truncated.
const OSC_LIMIT: usize = 1024;

const MAX_PARAMS: usize = 16;
const HISTORY_LIMIT: usize = 2000;

/// Snapshot layout the UI layer decodes; bumped when the array shape changes.
pub const SNAPSHOT_FORMAT_VERSION: u32 = 2;

/// Header words in front of the cell array: 12 mode/geometry ints, the format
/// version and the number of entries in the trailing hyperlink table.
pub const SNAPSHOT_HEADER: usize = 14;

/// Ints per cell in a snapshot: codepoint, fg, bg, attr, link id.
pub const SNAPSHOT_CELL: usize = 5;

/// Longest hyperlink target kept; anything longer is dropped instead of stored.
const LINK_URI_MAX: usize = 512;

/// Distinct hyperlink targets remembered per screen. Old ones are dropped, and
/// cells that pointed at them simply lose their underline.
const LINK_LIMIT: usize = 64;

#[derive(Clone, Copy)]
pub struct Cell {
    pub ch: char,
    pub fg: u32,
    pub bg: u32,
    pub attr: u8,
    /// 1-based index into [`Screen::links`], 0 when the cell is not a link.
    pub link: u16,
}

impl Cell {
    fn blank(bg: u32) -> Self {
        Cell {
            ch: ' ',
            fg: DEFAULT_FG,
            bg,
            attr: 0,
            link: 0,
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum State {
    Ground,
    Escape,
    Csi,
    Osc,
    OscEsc,
    Charset,
}

/// Primary buffer parked while the alternate screen is active.
struct SavedBuffer {
    cells: Vec<Cell>,
    cx: usize,
    cy: usize,
    scroll_top: usize,
    scroll_bot: usize,
}

pub struct Screen {
    pub cols: usize,
    pub rows: usize,
    cells: Vec<Cell>,
    cx: usize,
    cy: usize,
    saved_cx: usize,
    saved_cy: usize,
    scroll_top: usize,
    scroll_bot: usize,
    wrap_pending: bool,
    cursor_visible: bool,
    state: State,
    params: [u16; MAX_PARAMS],
    nparams: usize,
    param: u16,
    has_param: bool,
    private: u8,
    cur_fg: u32,
    cur_bg: u32,
    cur_attr: u8,
    utf8: Vec<u8>,

    history: VecDeque<Vec<Cell>>,
    scroll_offset: usize,
    alt_active: bool,
    saved_buffer: Option<SavedBuffer>,
    bell_count: u64,
    mouse_flags: u16,
    app_cursor: bool,
    bracketed_paste: bool,
    title: String,
    title_version: u32,
    osc_buf: Vec<u8>,
    origin_mode: bool,
    pending: Vec<u8>,
    clipboard: String,
    clipboard_version: u32,
    /// Link id applied to newly written cells (`OSC 8`), 0 for plain text.
    cur_link: u16,
    /// Hyperlink targets, 1-based so that 0 can mean "not a link".
    links: Vec<String>,
}

impl Screen {
    pub fn new(cols: usize, rows: usize) -> Self {
        let cols = cols.max(1);
        let rows = rows.max(1);
        let mut s = Screen {
            cols,
            rows,
            cells: vec![Cell::blank(DEFAULT_BG); cols * rows],
            cx: 0,
            cy: 0,
            saved_cx: 0,
            saved_cy: 0,
            scroll_top: 0,
            scroll_bot: rows - 1,
            wrap_pending: false,
            cursor_visible: true,
            state: State::Ground,
            params: [0; MAX_PARAMS],
            nparams: 0,
            param: 0,
            has_param: false,
            private: 0,
            cur_fg: DEFAULT_FG,
            cur_bg: DEFAULT_BG,
            cur_attr: 0,
            utf8: Vec::with_capacity(4),
            history: VecDeque::new(),
            scroll_offset: 0,
            alt_active: false,
            saved_buffer: None,
            bell_count: 0,
            mouse_flags: 0,
            app_cursor: false,
            bracketed_paste: false,
            title: String::new(),
            title_version: 0,
            osc_buf: Vec::new(),
            origin_mode: false,
            pending: Vec::new(),
            clipboard: String::new(),
            clipboard_version: 0,
            cur_link: 0,
            links: Vec::new(),
        };
        s.hard_reset();
        s
    }

    pub fn cursor(&self) -> (usize, usize, bool) {
        (
            self.cx,
            self.cy,
            self.cursor_visible && self.scroll_offset == 0,
        )
    }

    pub fn scroll_offset(&self) -> usize {
        self.scroll_offset
    }

    pub fn history_len(&self) -> usize {
        self.history.len()
    }

    pub fn is_alt_screen(&self) -> bool {
        self.alt_active
    }

    /// Positive `lines` moves back into history, negative returns to the live
    /// screen. Clamped to the available history.
    pub fn scroll_by(&mut self, lines: i32) {
        let max = self.history.len();
        let next = if lines >= 0 {
            (self.scroll_offset + lines as usize).min(max)
        } else {
            self.scroll_offset.saturating_sub((-lines) as usize)
        };
        self.scroll_offset = next;
    }

    pub fn scroll_to_bottom(&mut self) {
        self.scroll_offset = 0;
    }

    /// Serialize the viewport for the UI layer.
    ///
    /// Layout (format version 2): `[cols, rows, cursor_visible, cursor_x,
    /// cursor_y, scroll_offset, history_len, app_cursor, bracketed_paste,
    /// title_version, mouse_flags, clipboard_version, format_version,
    /// link_count]`, then `(codepoint, fg, bg, attr, link_id) * cols * rows`,
    /// then the hyperlink table: `link_count` entries of `(utf16_len, units..)`.
    ///
    /// The table is a tail instead of a fixed-size block so that a screen with
    /// no links costs two ints, not 64 URIs, on every frame.
    pub fn export(&self, out: &mut Vec<i32>) {
        let (cx, cy, visible) = self.cursor();
        out.push(self.cols as i32);
        out.push(self.rows as i32);
        out.push(if visible { 1 } else { 0 });
        out.push(cx as i32);
        out.push(cy as i32);
        out.push(self.scroll_offset as i32);
        out.push(self.history.len() as i32);
        out.push(if self.app_cursor { 1 } else { 0 });
        out.push(if self.bracketed_paste { 1 } else { 0 });
        out.push(self.title_version as i32);
        out.push(self.mouse_flags as i32);
        out.push(self.clipboard_version as i32);
        out.push(SNAPSHOT_FORMAT_VERSION as i32);
        out.push(self.links.len() as i32);

        for y in 0..self.rows {
            for x in 0..self.cols {
                let cell = self.visible_cell(x, y);
                out.push(cell.ch as u32 as i32);
                out.push(cell.fg as i32);
                out.push(cell.bg as i32);
                out.push(cell.attr as i32);
                out.push(cell.link as i32);
            }
        }

        // UTF-16 units, because the decoder on the other side is Java and its
        // strings are UTF-16. Encoding to UTF-8 here would need a decoder there.
        for link in &self.links {
            let units: Vec<u16> = link.encode_utf16().collect();
            out.push(units.len() as i32);
            for unit in units {
                out.push(unit as i32);
            }
        }
    }

    fn visible_cell(&self, x: usize, y: usize) -> Cell {
        let start = self.history.len().saturating_sub(self.scroll_offset);
        let absolute = start + y;
        if absolute < self.history.len() {
            self.history
                .get(absolute)
                .and_then(|row| row.get(x))
                .copied()
                .unwrap_or(Cell::blank(DEFAULT_BG))
        } else {
            let gy = absolute - self.history.len();
            if gy < self.rows {
                self.cells[gy * self.cols + x]
            } else {
                Cell::blank(DEFAULT_BG)
            }
        }
    }

    pub fn resize(&mut self, cols: usize, rows: usize) {
        let cols = cols.max(1);
        let rows = rows.max(1);
        if cols == self.cols && rows == self.rows {
            return;
        }
        let mut cells = vec![Cell::blank(self.cur_bg); cols * rows];
        let copy_cols = cols.min(self.cols);
        let copy_rows = rows.min(self.rows);
        for y in 0..copy_rows {
            for x in 0..copy_cols {
                cells[y * cols + x] = self.cells[y * self.cols + x];
            }
        }
        self.cells = cells;

        for row in self.history.iter_mut() {
            row.resize(cols, Cell::blank(DEFAULT_BG));
        }
        if let Some(saved) = self.saved_buffer.as_mut() {
            let mut resized = vec![Cell::blank(DEFAULT_BG); cols * rows];
            let c = cols.min(self.cols);
            let r = rows.min(self.rows);
            for y in 0..r {
                for x in 0..c {
                    resized[y * cols + x] = saved.cells[y * self.cols + x];
                }
            }
            saved.cells = resized;
            saved.cx = saved.cx.min(cols - 1);
            saved.cy = saved.cy.min(rows - 1);
        }

        self.cols = cols;
        self.rows = rows;
        self.scroll_top = 0;
        self.scroll_bot = rows - 1;
        self.cx = self.cx.min(cols - 1);
        self.cy = self.cy.min(rows - 1);
        self.scroll_offset = 0;
        self.wrap_pending = false;
    }

    pub fn feed(&mut self, bytes: &[u8]) {
        for &b in bytes {
            if self.state == State::Ground && b >= 0x20 && b != 0x7f {
                self.push_utf8(b);
            } else if b == 0x7f {
                // DEL: ignore
            } else {
                self.flush_utf8();
                self.handle_control(b);
            }
        }
    }

    // ---- input decoding -------------------------------------------------

    fn push_utf8(&mut self, b: u8) {
        self.utf8.push(b);
        let first = self.utf8[0];
        let need = if first < 0x80 {
            1
        } else if first >> 5 == 0b110 {
            2
        } else if first >> 4 == 0b1110 {
            3
        } else if first >> 3 == 0b11110 {
            4
        } else {
            1
        };
        if self.utf8.len() < need {
            return;
        }
        match std::str::from_utf8(&self.utf8) {
            Ok(s) => {
                let chars: Vec<char> = s.chars().collect();
                for c in chars {
                    self.put_char(c);
                }
                self.utf8.clear();
            }
            Err(_) => {
                if self.utf8.len() >= need {
                    self.put_char('\u{FFFD}');
                    self.utf8.clear();
                }
            }
        }
    }

    fn flush_utf8(&mut self) {
        if !self.utf8.is_empty() {
            if let Ok(s) = std::str::from_utf8(&self.utf8) {
                let chars: Vec<char> = s.chars().collect();
                for c in chars {
                    self.put_char(c);
                }
            }
            self.utf8.clear();
        }
    }

    // ---- parser ---------------------------------------------------------

    fn handle_control(&mut self, b: u8) {
        match self.state {
            State::Ground => match b {
                0x1b => self.state = State::Escape,
                0x0a..=0x0c => self.linefeed(),
                0x0d => {
                    self.cx = 0;
                    self.wrap_pending = false;
                }
                0x08 => {
                    if self.cx > 0 {
                        self.cx -= 1;
                    }
                    self.wrap_pending = false;
                }
                0x09 => {
                    let next = ((self.cx / 8) + 1) * 8;
                    self.cx = next.min(self.cols - 1);
                    self.wrap_pending = false;
                }
                0x07 => self.bell_count = self.bell_count.wrapping_add(1),
                _ => {}
            },
            State::Escape => self.escape(b),
            State::Csi => self.csi(b),
            State::Osc => {
                if b == 0x07 {
                    self.finish_osc();
                } else if b == 0x1b {
                    self.state = State::OscEsc;
                } else if self.osc_buf.len() < OSC_LIMIT {
                    self.osc_buf.push(b);
                }
            }
            State::OscEsc => {
                if b == b'\\' {
                    self.finish_osc();
                } else {
                    self.state = State::Osc;
                }
            }
            State::Charset => self.state = State::Ground,
        }
    }

    fn escape(&mut self, b: u8) {
        self.state = State::Ground;
        match b {
            b'[' => {
                self.reset_params();
                self.state = State::Csi;
            }
            b']' => {
                self.osc_buf.clear();
                self.state = State::Osc;
            }
            b'(' | b')' | b'*' | b'+' => self.state = State::Charset,
            b'7' => {
                self.saved_cx = self.cx;
                self.saved_cy = self.cy;
            }
            b'8' => {
                self.cx = self.saved_cx.min(self.cols - 1);
                self.cy = self.saved_cy.min(self.rows - 1);
            }
            b'D' => self.linefeed(),
            b'M' => self.reverse_index(),
            b'E' => {
                self.cx = 0;
                self.linefeed();
            }
            b'c' => self.hard_reset(),
            _ => {}
        }
    }

    fn reset_params(&mut self) {
        self.params = [0; MAX_PARAMS];
        self.nparams = 0;
        self.param = 0;
        self.has_param = false;
        self.private = 0;
    }

    fn push_param(&mut self) {
        if self.nparams < MAX_PARAMS {
            self.params[self.nparams] = if self.has_param { self.param } else { 0 };
            self.nparams += 1;
        }
        self.param = 0;
        self.has_param = false;
    }

    fn csi(&mut self, b: u8) {
        if b.is_ascii_digit() {
            self.param = self
                .param
                .saturating_mul(10)
                .saturating_add((b - b'0') as u16);
            self.has_param = true;
            return;
        }
        if b == b';' || b == b':' {
            self.push_param();
            return;
        }
        if self.nparams == 0 && !self.has_param && matches!(b, b'?' | b'>' | b'<' | b'=') {
            self.private = b;
            return;
        }
        if (0x40..=0x7e).contains(&b) {
            self.push_param();
            self.state = State::Ground;
            self.dispatch(b);
        } else {
            self.state = State::Ground;
        }
    }

    fn dispatch(&mut self, cmd: u8) {
        let params = self.params;
        let n = self.nparams;
        let p = |i: usize| -> usize { *params.get(i).unwrap_or(&0) as usize };
        let pn = |i: usize| -> usize { p(i).max(1) };

        match cmd {
            b'A' => self.cy = self.cy.saturating_sub(pn(0)),
            b'B' | b'e' => self.cy = (self.cy + pn(0)).min(self.rows - 1),
            b'C' | b'a' => self.cx = (self.cx + pn(0)).min(self.cols - 1),
            b'D' => self.cx = self.cx.saturating_sub(pn(0)),
            b'E' => {
                self.cx = 0;
                self.cy = (self.cy + pn(0)).min(self.rows - 1);
            }
            b'F' => {
                self.cx = 0;
                self.cy = self.cy.saturating_sub(pn(0));
            }
            b'G' | b'`' => self.cx = (pn(0) - 1).min(self.cols - 1),
            b'd' => {
                let row = self.address_row(pn(0));
                self.cy = row;
                self.wrap_pending = false;
            }
            b'H' | b'f' => {
                self.cy = self.address_row(pn(0));
                self.cx = (pn(1) - 1).min(self.cols - 1);
                self.wrap_pending = false;
            }
            // DSR: answer 5n always and 6n with the 1-based cursor position, so
            // readline and full-screen apps stop guessing where the cursor is.
            b'n' => match p(0) {
                5 => self.reply(b"\x1b[0n"),
                6 => {
                    let col = self.cx + 1;
                    let row = self.origin_mode_report_row();
                    let answer = format!("\x1b[{row};{col}R");
                    self.reply(answer.as_bytes());
                }
                _ => {}
            },
            b'J' => self.erase_display(p(0)),
            b'K' => self.erase_line(p(0)),
            b'L' => self.insert_lines(pn(0)),
            b'M' => self.delete_lines(pn(0)),
            b'P' => self.delete_chars(pn(0)),
            b'@' => self.insert_chars(pn(0)),
            b'X' => {
                let count = pn(0);
                for i in 0..count {
                    let x = self.cx + i;
                    if x < self.cols {
                        self.cells[self.cy * self.cols + x] = Cell::blank(self.cur_bg);
                    }
                }
            }
            b'S' => self.scroll_up(pn(0)),
            b'T' => self.scroll_down(pn(0)),
            b'r' => {
                let top = pn(0) - 1;
                let bot = if p(1) == 0 {
                    self.rows - 1
                } else {
                    (p(1) - 1).min(self.rows - 1)
                };
                if top < bot {
                    self.scroll_top = top;
                    self.scroll_bot = bot;
                    self.cx = 0;
                    self.cy = top;
                }
            }
            b's' => {
                self.saved_cx = self.cx;
                self.saved_cy = self.cy;
            }
            b'u' => {
                self.cx = self.saved_cx.min(self.cols - 1);
                self.cy = self.saved_cy.min(self.rows - 1);
            }
            b'm' => self.sgr(n),
            b'h' => self.set_modes(n, true),
            b'l' => self.set_modes(n, false),
            _ => {}
        }
        self.wrap_pending = false;
    }

    fn set_modes(&mut self, n: usize, on: bool) {
        if self.private != b'?' {
            return;
        }
        for i in 0..n {
            match self.params[i] {
                1 => self.app_cursor = on,
                6 => {
                    // Origin mode: addressing is relative to the scroll region.
                    self.origin_mode = on;
                    self.cx = 0;
                    self.cy = if on { self.scroll_top } else { 0 };
                    self.wrap_pending = false;
                }
                25 => self.cursor_visible = on,
                2004 => self.bracketed_paste = on,
                1000 | 1002 | 1003 => {
                    let bits = match self.params[i] {
                        1002 => MOUSE_ENABLED | MOUSE_DRAG,
                        1003 => MOUSE_ENABLED | MOUSE_DRAG | MOUSE_MOVE,
                        _ => MOUSE_ENABLED,
                    };
                    if on {
                        self.mouse_flags |= bits;
                    } else {
                        // Any tracking mode being disabled stops all motion
                        // reporting, so a later ?1000 cannot inherit a stale
                        // drag flag from an earlier ?1002.
                        self.mouse_flags &= !(MOUSE_ENABLED | MOUSE_DRAG | MOUSE_MOVE);
                    }
                }
                1006 => {
                    if on {
                        self.mouse_flags |= MOUSE_SGR;
                    } else {
                        self.mouse_flags &= !MOUSE_SGR;
                    }
                }
                47 | 1047 | 1049 => {
                    if on {
                        self.enter_alt();
                    } else {
                        self.exit_alt();
                    }
                }
                1048 => {
                    if on {
                        self.saved_cx = self.cx;
                        self.saved_cy = self.cy;
                    } else {
                        self.cx = self.saved_cx.min(self.cols - 1);
                        self.cy = self.saved_cy.min(self.rows - 1);
                    }
                }
                _ => {}
            }
        }
    }

    fn enter_alt(&mut self) {
        if self.alt_active {
            return;
        }
        let saved = SavedBuffer {
            cells: std::mem::replace(
                &mut self.cells,
                vec![Cell::blank(DEFAULT_BG); self.cols * self.rows],
            ),
            cx: self.cx,
            cy: self.cy,
            scroll_top: self.scroll_top,
            scroll_bot: self.scroll_bot,
        };
        self.saved_buffer = Some(saved);
        self.alt_active = true;
        self.cx = 0;
        self.cy = 0;
        self.scroll_top = 0;
        self.scroll_bot = self.rows - 1;
        self.wrap_pending = false;
        self.scroll_offset = 0;
    }

    fn exit_alt(&mut self) {
        if !self.alt_active {
            return;
        }
        if let Some(saved) = self.saved_buffer.take() {
            self.cells = saved.cells;
            self.cx = saved.cx.min(self.cols - 1);
            self.cy = saved.cy.min(self.rows - 1);
            self.scroll_top = saved.scroll_top.min(self.rows - 1);
            self.scroll_bot = saved.scroll_bot.min(self.rows - 1);
            if self.scroll_top >= self.scroll_bot {
                self.scroll_top = 0;
                self.scroll_bot = self.rows - 1;
            }
        }
        self.alt_active = false;
        self.scroll_offset = 0;
        self.wrap_pending = false;
    }

    fn sgr(&mut self, n: usize) {
        let params = self.params;
        if n == 0 {
            self.cur_fg = DEFAULT_FG;
            self.cur_bg = DEFAULT_BG;
            self.cur_attr = 0;
            return;
        }
        let mut i = 0;
        while i < n {
            let c = params[i];
            match c {
                0 => {
                    self.cur_fg = DEFAULT_FG;
                    self.cur_bg = DEFAULT_BG;
                    self.cur_attr = 0;
                }
                1 => self.cur_attr |= ATTR_BOLD,
                2 => self.cur_attr |= ATTR_DIM,
                3 => self.cur_attr |= ATTR_ITALIC,
                4 => self.cur_attr |= ATTR_UNDERLINE,
                7 => self.cur_attr |= ATTR_REVERSE,
                21 | 22 => self.cur_attr &= !(ATTR_BOLD | ATTR_DIM),
                23 => self.cur_attr &= !ATTR_ITALIC,
                24 => self.cur_attr &= !ATTR_UNDERLINE,
                27 => self.cur_attr &= !ATTR_REVERSE,
                30..=37 => self.cur_fg = ansi_color((c - 30) as u8),
                39 => self.cur_fg = DEFAULT_FG,
                40..=47 => self.cur_bg = ansi_color((c - 40) as u8),
                49 => self.cur_bg = DEFAULT_BG,
                90..=97 => self.cur_fg = ansi_color((c - 90 + 8) as u8),
                100..=107 => self.cur_bg = ansi_color((c - 100 + 8) as u8),
                38 | 48 => {
                    let is_fg = c == 38;
                    if i + 1 < n {
                        match params[i + 1] {
                            5 => {
                                if i + 2 < n {
                                    let color = xterm256(params[i + 2] as u8);
                                    if is_fg {
                                        self.cur_fg = color;
                                    } else {
                                        self.cur_bg = color;
                                    }
                                }
                                i += 2;
                            }
                            2 => {
                                if i + 4 < n {
                                    let color = rgb(
                                        params[i + 2] as u8,
                                        params[i + 3] as u8,
                                        params[i + 4] as u8,
                                    );
                                    if is_fg {
                                        self.cur_fg = color;
                                    } else {
                                        self.cur_bg = color;
                                    }
                                }
                                i += 4;
                            }
                            _ => {}
                        }
                    }
                }
                _ => {}
            }
            i += 1;
        }
    }

    // ---- grid operations -------------------------------------------------

    fn put_char(&mut self, c: char) {
        let width = char_width(c);
        if width == 0 {
            // Combining marks have nowhere to live in a cell grid; dropping them
            // is better than printing a replacement glyph in the wrong column.
            return;
        }
        if self.wrap_pending {
            self.cx = 0;
            self.linefeed();
        }
        // A double-width character never straddles the right edge.
        if width == 2 && self.cx + 1 >= self.cols {
            self.cx = 0;
            self.linefeed();
        }

        let idx = self.cy * self.cols + self.cx;
        // Overwriting half of an older wide character must clear the other half.
        if width == 1
            && idx + 1 < self.cells.len()
            && self.cells[idx + 1].attr & ATTR_WIDE_CONT != 0
        {
            self.cells[idx + 1] = Cell::blank(self.cur_bg);
        }
        if self.cells[idx].attr & ATTR_WIDE_CONT != 0 && idx > 0 {
            self.cells[idx - 1] = Cell::blank(self.cur_bg);
        }

        self.cells[idx] = Cell {
            ch: c,
            fg: self.cur_fg,
            bg: self.cur_bg,
            attr: self.cur_attr,
            link: self.cur_link,
        };
        if width == 2 {
            if let Some(next) = self.cells.get_mut(idx + 1) {
                *next = Cell {
                    ch: ' ',
                    fg: self.cur_fg,
                    bg: self.cur_bg,
                    attr: self.cur_attr | ATTR_WIDE_CONT,
                    link: self.cur_link,
                };
            }
        }

        let advance = width;
        if self.cx + advance >= self.cols {
            self.cx = self.cols - 1;
            self.wrap_pending = true;
        } else {
            self.cx += advance;
        }
    }

    fn linefeed(&mut self) {
        self.wrap_pending = false;
        if self.cy == self.scroll_bot {
            self.scroll_up(1);
        } else if self.cy + 1 < self.rows {
            self.cy += 1;
        }
    }

    fn reverse_index(&mut self) {
        if self.cy == self.scroll_top {
            self.scroll_down(1);
        } else if self.cy > 0 {
            self.cy -= 1;
        }
    }

    /// Move the top row of the primary screen into history.
    fn capture_history(&mut self) {
        if self.alt_active || self.scroll_top != 0 {
            return;
        }
        let row: Vec<Cell> = self.cells[0..self.cols].to_vec();
        self.history.push_back(row);
        while self.history.len() > HISTORY_LIMIT {
            self.history.pop_front();
        }
    }

    fn scroll_up(&mut self, n: usize) {
        let top = self.scroll_top;
        let bot = self.scroll_bot;
        if top >= bot || bot >= self.rows {
            return;
        }
        let n = n.min(bot - top + 1);
        let cols = self.cols;
        for _ in 0..n {
            self.capture_history();
            for y in top..bot {
                for x in 0..cols {
                    self.cells[y * cols + x] = self.cells[(y + 1) * cols + x];
                }
            }
            for x in 0..cols {
                self.cells[bot * cols + x] = Cell::blank(self.cur_bg);
            }
        }
    }

    fn scroll_down(&mut self, n: usize) {
        let top = self.scroll_top;
        let bot = self.scroll_bot;
        if top >= bot || bot >= self.rows {
            return;
        }
        let n = n.min(bot - top + 1);
        let cols = self.cols;
        for _ in 0..n {
            let mut y = bot;
            while y > top {
                for x in 0..cols {
                    self.cells[y * cols + x] = self.cells[(y - 1) * cols + x];
                }
                y -= 1;
            }
            // Pulling lines down at the top of the screen pulls a line back
            // out of history instead of blanking it.
            let pulled = if top == 0 && !self.alt_active {
                self.history.pop_back()
            } else {
                None
            };
            match pulled {
                Some(row) => {
                    for x in 0..cols {
                        self.cells[top * cols + x] = row
                            .get(x)
                            .copied()
                            .unwrap_or_else(|| Cell::blank(self.cur_bg));
                    }
                }
                None => {
                    for x in 0..cols {
                        self.cells[top * cols + x] = Cell::blank(self.cur_bg);
                    }
                }
            }
        }
    }

    fn erase_display(&mut self, mode: usize) {
        match mode {
            0 => {
                self.erase_line(0);
                for y in (self.cy + 1)..self.rows {
                    self.clear_row(y);
                }
            }
            1 => {
                self.erase_line(1);
                for y in 0..self.cy {
                    self.clear_row(y);
                }
            }
            2 => {
                for y in 0..self.rows {
                    self.clear_row(y);
                }
            }
            _ => {
                for y in 0..self.rows {
                    self.clear_row(y);
                }
                self.history.clear();
                self.scroll_offset = 0;
            }
        }
    }

    fn erase_line(&mut self, mode: usize) {
        let cols = self.cols;
        let row = self.cy;
        match mode {
            0 => {
                for x in self.cx..cols {
                    self.cells[row * cols + x] = Cell::blank(self.cur_bg);
                }
            }
            1 => {
                for x in 0..=self.cx.min(cols - 1) {
                    self.cells[row * cols + x] = Cell::blank(self.cur_bg);
                }
            }
            _ => self.clear_row(row),
        }
    }

    fn clear_row(&mut self, y: usize) {
        let cols = self.cols;
        for x in 0..cols {
            self.cells[y * cols + x] = Cell::blank(self.cur_bg);
        }
    }

    fn insert_lines(&mut self, n: usize) {
        if self.cy < self.scroll_top || self.cy > self.scroll_bot {
            return;
        }
        let top = self.cy;
        let bot = self.scroll_bot;
        let cols = self.cols;
        let n = n.min(bot - top + 1);
        for _ in 0..n {
            let mut y = bot;
            while y > top {
                for x in 0..cols {
                    self.cells[y * cols + x] = self.cells[(y - 1) * cols + x];
                }
                y -= 1;
            }
            for x in 0..cols {
                self.cells[top * cols + x] = Cell::blank(self.cur_bg);
            }
        }
    }

    fn delete_lines(&mut self, n: usize) {
        if self.cy < self.scroll_top || self.cy > self.scroll_bot {
            return;
        }
        let top = self.cy;
        let bot = self.scroll_bot;
        let cols = self.cols;
        let n = n.min(bot - top + 1);
        for _ in 0..n {
            for y in top..bot {
                for x in 0..cols {
                    self.cells[y * cols + x] = self.cells[(y + 1) * cols + x];
                }
            }
            for x in 0..cols {
                self.cells[bot * cols + x] = Cell::blank(self.cur_bg);
            }
        }
    }

    fn delete_chars(&mut self, n: usize) {
        let cols = self.cols;
        let row = self.cy;
        let n = n.min(cols - self.cx);
        for x in self.cx..cols {
            let src = x + n;
            self.cells[row * cols + x] = if src < cols {
                self.cells[row * cols + src]
            } else {
                Cell::blank(self.cur_bg)
            };
        }
    }

    fn insert_chars(&mut self, n: usize) {
        let cols = self.cols;
        let row = self.cy;
        let n = n.min(cols - self.cx);
        let mut x = cols - 1;
        while x >= self.cx {
            let src = x.checked_sub(n);
            self.cells[row * cols + x] = match src {
                Some(s) => self.cells[row * cols + s],
                None => Cell::blank(self.cur_bg),
            };
            if x == 0 {
                break;
            }
            x -= 1;
        }
    }

    pub fn bell_count(&self) -> u64 {
        self.bell_count
    }

    pub fn mouse_mode(&self) -> u16 {
        self.mouse_flags
    }

    /// Row for a 1-based CUP/VPA parameter, honouring origin mode.
    fn address_row(&self, one_based: usize) -> usize {
        if self.origin_mode {
            let row = self.scroll_top + one_based - 1;
            row.min(self.scroll_bot)
        } else {
            (one_based - 1).min(self.rows - 1)
        }
    }

    /// Row reported by DSR 6n: 1-based inside the scroll region in origin mode.
    fn origin_mode_report_row(&self) -> usize {
        if self.origin_mode {
            self.cy.saturating_sub(self.scroll_top) + 1
        } else {
            self.cy + 1
        }
    }

    /// Queues bytes for the child; used by DSR answers.
    fn reply(&mut self, bytes: &[u8]) {
        if self.pending.len() + bytes.len() <= REPLY_LIMIT {
            self.pending.extend_from_slice(bytes);
        }
    }

    /// Drains queued replies; the reader thread forwards them to the PTY.
    pub fn take_replies(&mut self) -> Vec<u8> {
        std::mem::take(&mut self.pending)
    }

    /// OSC 0/2 set the title, OSC 52 writes the clipboard; everything else is
    /// dropped once its terminator arrives.
    fn finish_osc(&mut self) {
        self.state = State::Ground;
        let raw = std::mem::take(&mut self.osc_buf);
        let text = String::from_utf8_lossy(&raw).into_owned();
        let (kind, body) = match text.split_once(';') {
            Some(parts) => parts,
            None => return,
        };
        match kind {
            "0" | "2" => self.set_title(body),
            "8" => self.set_link(body),
            "52" => self.store_clipboard(body),
            _ => {}
        }
    }

    fn set_title(&mut self, body: &str) {
        let cleaned: String = body.chars().filter(|c| !c.is_control()).collect();
        let trimmed = cleaned.trim();
        if trimmed.is_empty() || self.title == trimmed {
            return;
        }
        self.title.clear();
        self.title.push_str(trimmed);
        self.title_version = self.title_version.wrapping_add(1);
    }

    /// `OSC 8 ; <params> ; <uri>`, where the params are `key=value` pairs. Only
    /// `id=` is meaningful for a client and it is not needed here: targets are
    /// interned, so pointing at the same URI again reuses the same entry.
    ///
    /// An empty URI ends the hyperlink, which is how most tools close a run.
    fn set_link(&mut self, body: &str) {
        let uri = match body.split_once(';') {
            Some((_params, uri)) => uri.trim(),
            None => "",
        };
        if uri.is_empty() {
            self.cur_link = 0;
            return;
        }
        let cleaned: String = uri.chars().filter(|c| !c.is_control()).collect();
        if cleaned.is_empty() || cleaned.len() > LINK_URI_MAX {
            self.cur_link = 0;
            return;
        }
        let known = self
            .links
            .iter()
            .position(|known| known.as_str() == cleaned.as_str());
        if let Some(index) = known {
            self.cur_link = index as u16 + 1;
            return;
        }
        if self.links.len() >= LINK_LIMIT {
            // Full table: print the text as plain text rather than reuse an id.
            self.cur_link = 0;
            return;
        }
        self.links.push(cleaned);
        self.cur_link = self.links.len() as u16;
    }

    /// Hyperlink target for a 1-based id, `None` for 0 or an unknown id.
    pub fn link_uri(&self, id: u16) -> Option<&str> {
        if id == 0 {
            return None;
        }
        self.links.get(id as usize - 1).map(|uri| uri.as_str())
    }

    pub fn link_count(&self) -> usize {
        self.links.len()
    }

    /// `OSC 52 ; <selection> ; <base64>`; there is only one clipboard here, so
    /// the selection letter is ignored. A `?` payload is a read request, which
    /// this terminal does not answer.
    fn store_clipboard(&mut self, body: &str) {
        let payload = match body.split_once(';') {
            Some((_, data)) => data.trim(),
            None => return,
        };
        if payload.is_empty() || payload == "?" {
            return;
        }
        let bytes = match base64_decode(payload) {
            Some(bytes) => bytes,
            None => return,
        };
        let text = String::from_utf8_lossy(&bytes).into_owned();
        if text.is_empty() || text == self.clipboard {
            return;
        }
        self.clipboard = text;
        self.clipboard_version = self.clipboard_version.wrapping_add(1);
    }

    pub fn clipboard(&self) -> &str {
        &self.clipboard
    }

    pub fn clipboard_version(&self) -> u32 {
        self.clipboard_version
    }

    pub fn origin_mode(&self) -> bool {
        self.origin_mode
    }

    /// Application cursor keys (`DECCKM`): arrows become `ESC O A` instead of
    /// `ESC [ A`, which is what readline and vim expect in insert/screen mode.
    pub fn app_cursor(&self) -> bool {
        self.app_cursor
    }

    /// Bracketed paste (`?2004`): the client must wrap pasted text in
    /// `ESC [ 200 ~` ... `ESC [ 201 ~`.
    pub fn bracketed_paste(&self) -> bool {
        self.bracketed_paste
    }

    pub fn title(&self) -> &str {
        &self.title
    }

    pub fn title_version(&self) -> u32 {
        self.title_version
    }

    pub fn clear_history(&mut self) {
        self.history.clear();
        self.scroll_offset = 0;
    }

    /// Encodes a pointer event for the application, if it asked for mouse
    /// reporting. `kind`: 0 press, 1 release, 2 wheel up, 3 wheel down,
    /// 4 drag with a button held, 5 bare motion.
    pub fn encode_mouse(&self, kind: u8, col: usize, row: usize) -> Option<Vec<u8>> {
        if self.mouse_flags & MOUSE_ENABLED == 0 {
            return None;
        }
        // 4 = drag with a button held (`?1002`), 5 = bare motion (`?1003`).
        let (button, up, motion) = match kind {
            0 => (0u16, false, false),
            1 => (0u16, true, false),
            2 => (64u16, false, false),
            3 => (65u16, false, false),
            4 if self.mouse_flags & MOUSE_DRAG != 0 => (0u16, false, true),
            5 if self.mouse_flags & MOUSE_MOVE != 0 => (3u16, false, true),
            _ => return None,
        };
        // Bit 5 of the button byte means "this is a motion event".
        let code = if motion { button + 32 } else { button };
        let sgr = self.mouse_flags & MOUSE_SGR != 0;
        // X10 coordinates are a single byte offset by 32, so anything past 223
        // would wrap and point at a different cell.
        let limit = if sgr { 999 } else { 223 };
        let x = col.saturating_add(1).min(limit) as u16;
        let y = row.saturating_add(1).min(limit) as u16;

        let mut out = Vec::with_capacity(16);
        if sgr {
            let final_char = if up { 'm' } else { 'M' };
            out.extend_from_slice(format!("\x1b[<{};{};{}{}", code, x, y, final_char).as_bytes());
        } else {
            // X10 encoding: a release is button 3, coordinates are byte + 32.
            let legacy_button = if up { 3u8 } else { code as u8 };
            out.extend_from_slice(&[
                0x1b,
                b'[',
                b'M',
                32u8.wrapping_add(legacy_button),
                32u8.wrapping_add(x as u8),
                32u8.wrapping_add(y as u8),
            ]);
        }
        Some(out)
    }

    fn hard_reset(&mut self) {
        self.cx = 0;
        self.cy = 0;
        self.saved_cx = 0;
        self.saved_cy = 0;
        self.scroll_top = 0;
        self.scroll_bot = self.rows - 1;
        self.wrap_pending = false;
        self.cursor_visible = true;
        self.state = State::Ground;
        self.cur_fg = DEFAULT_FG;
        self.cur_bg = DEFAULT_BG;
        self.cur_attr = 0;
        self.utf8.clear();
        self.history.clear();
        self.scroll_offset = 0;
        self.alt_active = false;
        self.saved_buffer = None;
        self.bell_count = 0;
        self.mouse_flags = 0;
        self.app_cursor = false;
        self.bracketed_paste = false;
        self.origin_mode = false;
        self.cur_link = 0;
        self.links.clear();
        self.pending.clear();
        self.osc_buf.clear();
        for c in self.cells.iter_mut() {
            *c = Cell::blank(DEFAULT_BG);
        }
    }
}

/// Minimal base64 decoder for OSC 52 payloads; padding is optional and
/// whitespace is ignored, everything else is rejected.
fn base64_decode(input: &str) -> Option<Vec<u8>> {
    fn value(b: u8) -> Option<u32> {
        match b {
            b'A'..=b'Z' => Some((b - b'A') as u32),
            b'a'..=b'z' => Some((b - b'a') as u32 + 26),
            b'0'..=b'9' => Some((b - b'0') as u32 + 52),
            b'+' => Some(62),
            b'/' => Some(63),
            _ => None,
        }
    }
    let mut out = Vec::with_capacity(input.len() / 4 * 3 + 3);
    let mut acc: u32 = 0;
    let mut bits: u32 = 0;
    for &b in input.as_bytes() {
        if b == b'=' || b == b'\n' || b == b'\r' || b == b' ' {
            continue;
        }
        let v = value(b)?;
        acc = (acc << 6) | v;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push(((acc >> bits) & 0xff) as u8);
        }
    }
    Some(out)
}

pub fn ansi_color(i: u8) -> u32 {
    const PALETTE: [u32; 16] = [
        0x001C_1C1C,
        0x00CC_5555,
        0x004E_C94F,
        0x00E5_C07B,
        0x0052_8BD6,
        0x00C6_78DD,
        0x005F_C1B8,
        0x00D4_D4D4,
        0x0066_6666,
        0x00FF_6B6B,
        0x007A_F07E,
        0x00FF_D68A,
        0x007A_B7FF,
        0x00E9_9BF0,
        0x0086_E8DE,
        0x00FF_FFFF,
    ];
    PALETTE[(i as usize) % 16]
}

pub fn rgb(r: u8, g: u8, b: u8) -> u32 {
    ((r as u32) << 16) | ((g as u32) << 8) | (b as u32)
}

pub fn xterm256(n: u8) -> u32 {
    match n {
        0..=15 => ansi_color(n),
        16..=231 => {
            let i = (n - 16) as u32;
            let r = i / 36;
            let g = (i % 36) / 6;
            let b = i % 6;
            let level = |v: u32| if v == 0 { 0 } else { 55 + v * 40 };
            rgb(level(r) as u8, level(g) as u8, level(b) as u8)
        }
        _ => {
            let v = (8 + (n as u32 - 232) * 10) as u8;
            rgb(v, v, v)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn row_text(s: &Screen, y: usize) -> String {
        (0..s.cols)
            .map(|x| s.visible_cell(x, y).ch)
            .collect::<String>()
            .trim_end()
            .to_string()
    }

    #[test]
    fn plain_text_and_newline() {
        let mut s = Screen::new(20, 4);
        s.feed(b"hi\r\nthere");
        assert_eq!(row_text(&s, 0), "hi");
        assert_eq!(row_text(&s, 1), "there");
        assert_eq!(s.cursor(), (5, 1, true));
    }

    #[test]
    fn autowrap_moves_to_next_line() {
        let mut s = Screen::new(5, 3);
        s.feed(b"abcdefg");
        assert_eq!(row_text(&s, 0), "abcde");
        assert_eq!(row_text(&s, 1), "fg");
        assert_eq!(s.cursor(), (2, 1, true));
    }

    #[test]
    fn carriage_return_overwrites() {
        let mut s = Screen::new(10, 2);
        s.feed(b"hello\rbye");
        // "hello" written, CR moves the cursor back to column 0, "bye" overwrites the
        // first three cells: the row reads "byelo".
        assert_eq!(row_text(&s, 0), "byelo");
    }

    #[test]
    fn cursor_position_sequence() {
        let mut s = Screen::new(10, 5);
        s.feed(b"\x1b[3;4HX");
        assert_eq!(s.cells[2 * 10 + 3].ch, 'X');
        assert_eq!(s.cursor(), (4, 2, true));
    }

    #[test]
    fn erase_line_to_end() {
        let mut s = Screen::new(10, 2);
        s.feed(b"abcdef\x1b[1;4H\x1b[K");
        assert_eq!(row_text(&s, 0), "abc");
    }

    #[test]
    fn sgr_sets_color() {
        let mut s = Screen::new(10, 2);
        s.feed(b"\x1b[31mx");
        assert_eq!(s.cells[0].fg, ansi_color(1));
    }

    #[test]
    fn scrolls_at_bottom_and_keeps_history() {
        let mut s = Screen::new(6, 2);
        s.feed(b"a\r\nb\r\nc");
        assert_eq!(row_text(&s, 0), "b");
        assert_eq!(row_text(&s, 1), "c");
        assert_eq!(s.history_len(), 1);
        assert_eq!(s.history[0][0].ch, 'a');
    }

    #[test]
    fn scrollback_offset_shows_history() {
        let mut s = Screen::new(6, 2);
        s.feed(b"a\r\nb\r\nc");
        s.scroll_by(1);
        assert_eq!(s.scroll_offset(), 1);
        assert_eq!(row_text(&s, 0), "a");
        assert_eq!(row_text(&s, 1), "b");
        assert!(!s.cursor().2);
        s.scroll_by(-1);
        assert_eq!(s.scroll_offset(), 0);
        assert_eq!(row_text(&s, 1), "c");
    }

    #[test]
    fn alt_screen_restores_primary() {
        let mut s = Screen::new(10, 3);
        s.feed(b"primary");
        s.feed(b"\x1b[?1049h");
        assert!(s.is_alt_screen());
        assert_eq!(row_text(&s, 0), "");
        s.feed(b"alternate");
        assert_eq!(row_text(&s, 0), "alternate");
        s.feed(b"\x1b[?1049l");
        assert!(!s.is_alt_screen());
        assert_eq!(row_text(&s, 0), "primary");
    }

    #[test]
    fn alt_screen_does_not_pollute_history() {
        let mut s = Screen::new(6, 2);
        s.feed(b"\x1b[?1049h");
        s.feed(b"x\r\ny\r\nz");
        assert_eq!(s.history_len(), 0);
        s.feed(b"\x1b[?1049l");
        assert_eq!(s.history_len(), 0);
    }

    #[test]
    fn erase_display_three_clears_history() {
        let mut s = Screen::new(6, 2);
        s.feed(b"a\r\nb\r\nc");
        assert_eq!(s.history_len(), 1);
        s.feed(b"\x1b[3J");
        assert_eq!(s.history_len(), 0);
    }

    #[test]
    fn utf8_multibyte() {
        let mut s = Screen::new(10, 2);
        s.feed("héllo→".as_bytes());
        let text = row_text(&s, 0);
        assert!(text.starts_with("héllo"));
    }

    #[test]
    fn bell_is_counted() {
        let mut s = Screen::new(10, 2);
        s.feed(b"\x07\x07");
        assert_eq!(s.bell_count(), 2);
    }

    #[test]
    fn mouse_reporting_is_opt_in() {
        let s = Screen::new(10, 2);
        assert!(s.encode_mouse(0, 0, 0).is_none());
    }

    #[test]
    fn mouse_sgr_encoding() {
        let mut s = Screen::new(10, 5);
        s.feed(b"\x1b[?1000h\x1b[?1006h");
        assert_ne!(s.mouse_mode() & MOUSE_ENABLED, 0);
        let press = s.encode_mouse(0, 2, 1).unwrap();
        assert_eq!(String::from_utf8_lossy(&press), "\x1b[<0;3;2M");
        let release = s.encode_mouse(1, 2, 1).unwrap();
        assert_eq!(String::from_utf8_lossy(&release), "\x1b[<0;3;2m");
        let wheel = s.encode_mouse(2, 0, 0).unwrap();
        assert_eq!(String::from_utf8_lossy(&wheel), "\x1b[<64;1;1M");
    }

    #[test]
    fn mouse_legacy_encoding() {
        let mut s = Screen::new(10, 5);
        s.feed(b"\x1b[?1000h");
        let press = s.encode_mouse(0, 0, 0).unwrap();
        assert_eq!(press, vec![0x1b, b'[', b'M', 32, 33, 33]);
    }

    #[test]
    fn clear_history_drops_scrollback() {
        let mut s = Screen::new(6, 2);
        s.feed(b"a\r\nb\r\nc");
        assert_eq!(s.history_len(), 1);
        s.clear_history();
        assert_eq!(s.history_len(), 0);
        assert_eq!(s.scroll_offset(), 0);
    }

    #[test]
    fn cursor_hidden() {
        let mut s = Screen::new(10, 2);
        s.feed(b"\x1b[?25l");
        assert!(!s.cursor().2);
    }

    #[test]
    fn application_cursor_keys() {
        let mut s = Screen::new(10, 2);
        assert!(!s.app_cursor());
        s.feed(b"\x1b[?1h");
        assert!(s.app_cursor());
        s.feed(b"\x1b[?1l");
        assert!(!s.app_cursor());
        // A hard reset drops the mode as well.
        s.feed(b"\x1b[?1h\x1bc");
        assert!(!s.app_cursor());
    }

    #[test]
    fn bracketed_paste_mode() {
        let mut s = Screen::new(10, 2);
        assert!(!s.bracketed_paste());
        s.feed(b"\x1b[?2004h");
        assert!(s.bracketed_paste());
        s.feed(b"\x1b[?2004l");
        assert!(!s.bracketed_paste());
    }

    #[test]
    fn osc_title_with_bel_and_st() {
        let mut s = Screen::new(10, 2);
        assert_eq!(s.title(), "");
        s.feed(b"\x1b]0;shell \x07");
        assert_eq!(s.title(), "shell");
        assert_eq!(s.title_version(), 1);
        // Same title again: no version bump, so the UI does not re-render.
        s.feed(b"\x1b]2;shell\x07");
        assert_eq!(s.title_version(), 1);
        // ST terminator, and a title that arrives with colour bytes in it.
        s.feed(b"\x1b]2;vim file\x1b\\");
        assert_eq!(s.title(), "vim file");
        assert_eq!(s.title_version(), 2);
    }

    #[test]
    fn osc_non_title_kinds_are_ignored() {
        let mut s = Screen::new(10, 2);
        s.feed(b"\x1b]10;rgb:ffff/ffff/ffff\x07");
        assert_eq!(s.title(), "");
        assert_eq!(s.title_version(), 0);
    }

    #[test]
    fn snapshot_header_exposes_modes() {
        let mut s = Screen::new(3, 2);
        s.feed(b"\x1b[?1h\x1b[?2004h");
        let mut out = Vec::new();
        s.export(&mut out);
        assert_eq!(out.len(), 14 + 3 * 2 * 5);
        assert_eq!(out[0], 3);
        assert_eq!(out[1], 2);
        assert_eq!(out[7], 1);
        assert_eq!(out[8], 1);
        assert_eq!(out[9], 0);
        assert_eq!(out[10], 0);
        assert_eq!(out[11], 0);
        assert_eq!(out[12], SNAPSHOT_FORMAT_VERSION as i32);
        assert_eq!(out[13], 0);
    }

    #[test]
    fn dsr_reports_cursor_position() {
        let mut s = Screen::new(10, 5);
        s.feed(b"\x1b[3;4H");
        s.feed(b"\x1b[6n");
        assert_eq!(String::from_utf8_lossy(&s.take_replies()), "\x1b[3;4R");
        s.feed(b"\x1b[5n");
        assert_eq!(String::from_utf8_lossy(&s.take_replies()), "\x1b[0n");
        // Draining twice must not repeat the answer.
        assert!(s.take_replies().is_empty());
    }

    #[test]
    fn origin_mode_addresses_the_scroll_region() {
        let mut s = Screen::new(10, 6);
        s.feed(b"\x1b[2;4r");
        s.feed(b"\x1b[?6h");
        assert_eq!(s.cursor().1, 1);
        s.feed(b"\x1b[1;1H");
        assert_eq!(s.cursor(), (0, 1, true));
        s.feed(b"\x1b[6n");
        assert_eq!(String::from_utf8_lossy(&s.take_replies()), "\x1b[1;1R");
        // Addressing is clamped to the region bottom.
        s.feed(b"\x1b[9;1H");
        assert_eq!(s.cursor().1, 3);
        s.feed(b"\x1b[?6l");
        assert_eq!(s.cursor(), (0, 0, true));
    }

    #[test]
    fn width_table() {
        assert_eq!(char_width('a'), 1);
        assert_eq!(char_width('\u{4E2D}'), 2);
        assert_eq!(char_width('\u{1F600}'), 2);
        assert_eq!(char_width('\u{0301}'), 0);
        assert_eq!(char_width('\u{200B}'), 0);
    }

    #[test]
    fn wide_char_occupies_two_cells() {
        let mut s = Screen::new(6, 2);
        s.feed("\u{4E2D}".as_bytes());
        assert_eq!(row_text(&s, 0), "\u{4E2D}");
        assert_eq!(s.cursor(), (2, 0, true));
        let mut out = Vec::new();
        s.export(&mut out);
        // Cell (1, 0) attr word: header, then one cell, then the attr slot.
        let cont = 14 + 5 + 3;
        assert_eq!(out[cont] & ATTR_WIDE_CONT as i32, ATTR_WIDE_CONT as i32);
        // Overwriting the continuation cell clears the wide character next to it.
        s.feed(b"\x1b[1;2Ha");
        let mut out = Vec::new();
        s.export(&mut out);
        assert_eq!(out[cont] & ATTR_WIDE_CONT as i32, 0);
    }

    #[test]
    fn wide_char_wraps_instead_of_splitting() {
        let mut s = Screen::new(5, 2);
        s.feed(b"abcd");
        s.feed("\u{4E2D}".as_bytes());
        assert_eq!(row_text(&s, 0), "abcd");
        assert_eq!(row_text(&s, 1), "\u{4E2D}");
    }

    #[test]
    fn combining_marks_are_dropped() {
        let mut s = Screen::new(6, 2);
        s.feed("e\u{0301}x".as_bytes());
        assert_eq!(row_text(&s, 0), "ex");
        assert_eq!(s.cursor(), (2, 0, true));
    }

    #[test]
    fn osc52_sets_the_clipboard() {
        let mut s = Screen::new(10, 2);
        s.feed(b"\x1b]52;c;aGVsbG8=\x07");
        assert_eq!(s.clipboard(), "hello");
        assert_eq!(s.clipboard_version(), 1);
        // Same payload again: no version bump, so the UI does not re-copy.
        s.feed(b"\x1b]52;c;aGVsbG8=\x07");
        assert_eq!(s.clipboard_version(), 1);
        // A read request is not answered.
        s.feed(b"\x1b]52;c;?\x07");
        assert_eq!(s.clipboard_version(), 1);
        // Padding is optional.
        s.feed(b"\x1b]52;c;aGk\x07");
        assert_eq!(s.clipboard(), "hi");
        assert_eq!(s.clipboard_version(), 2);
    }

    #[test]
    fn mouse_motion_needs_tracking_mode() {
        let mut s = Screen::new(10, 5);
        s.feed(b"\x1b[?1002h\x1b[?1006h");
        let drag = s.encode_mouse(4, 1, 1).unwrap();
        assert_eq!(String::from_utf8_lossy(&drag), "\x1b[<32;2;2M");
        // Hover needs any-event tracking, so 1002 alone is not enough.
        assert!(s.encode_mouse(5, 1, 1).is_none());
        s.feed(b"\x1b[?1003h");
        let hover = s.encode_mouse(5, 1, 1).unwrap();
        assert_eq!(String::from_utf8_lossy(&hover), "\x1b[<35;2;2M");
        // Legacy encoding still works for drags.
        s.feed(b"\x1b[?1006l");
        let legacy = s.encode_mouse(4, 0, 0).unwrap();
        assert_eq!(legacy, vec![0x1b, b'[', b'M', 64, 33, 33]);
    }

    #[test]
    fn osc8_marks_the_cells_it_wraps() {
        let mut s = Screen::new(10, 2);
        s.feed(b"\x1b]8;;https://example.com\x07link\x1b]8;;\x07 plain");
        assert_eq!(row_text(&s, 0), "link plain");
        for x in 0..4 {
            assert_eq!(s.visible_cell(x, 0).link, 1, "cell {x} should be a link");
        }
        assert_eq!(s.visible_cell(4, 0).link, 0, "space closes the run");
        assert_eq!(s.visible_cell(5, 0).link, 0);
        assert_eq!(s.link_uri(1), Some("https://example.com"));
        assert_eq!(s.link_count(), 1);
    }

    #[test]
    fn osc8_st_terminator_works_too() {
        let mut s = Screen::new(8, 1);
        s.feed(b"\x1b]8;id=7;https://a.example\x1b\\xy\x1b]8;;\x1b\\z");
        assert_eq!(row_text(&s, 0), "xyz");
        assert_eq!(s.visible_cell(0, 0).link, 1);
        assert_eq!(s.visible_cell(1, 0).link, 1);
        assert_eq!(s.visible_cell(2, 0).link, 0);
    }

    #[test]
    fn osc8_targets_are_interned() {
        let mut s = Screen::new(8, 1);
        s.feed(b"\x1b]8;;https://a.example\x07a\x1b]8;;\x07");
        s.feed(b"\x1b]8;;https://b.example\x07b\x1b]8;;\x07");
        s.feed(b"\x1b]8;;https://a.example\x07c\x1b]8;;\x07");
        assert_eq!(s.link_count(), 2);
        assert_eq!(s.visible_cell(0, 0).link, 1);
        assert_eq!(s.visible_cell(1, 0).link, 2);
        assert_eq!(s.visible_cell(2, 0).link, 1);
    }

    #[test]
    fn osc8_rejects_oversized_and_empty_targets() {
        let mut s = Screen::new(8, 1);
        let long = "x".repeat(LINK_URI_MAX + 1);
        let seq = format!("\x1b]8;;{long}\x07a");
        s.feed(seq.as_bytes());
        assert_eq!(s.link_count(), 0);
        assert_eq!(s.visible_cell(0, 0).link, 0);
        // A bare `OSC 8 ; ;` is a valid close, not a link to the empty string.
        s.feed(b"\x1b]8;;\x07b");
        assert_eq!(s.visible_cell(1, 0).link, 0);
        assert_eq!(s.link_uri(0), None);
    }

    #[test]
    fn osc8_survives_scrolling_into_history() {
        let mut s = Screen::new(4, 2);
        s.feed(b"\x1b]8;;https://a.example\x07top\x1b]8;;\x07\r\n");
        s.feed(b"one\r\ntwo");
        let mut out = Vec::new();
        s.export(&mut out);
        // Header, then two rows of five ints, then the table.
        assert_eq!(out[12], SNAPSHOT_FORMAT_VERSION as i32);
        assert_eq!(out[13], 1);
        // The linked row scrolled off the top, so the live grid has no links.
        assert_eq!(out[14 + 4], 0);
        // Scroll back one line: the row from history comes back with its link.
        s.scroll_by(1);
        let mut history = Vec::new();
        s.export(&mut history);
        assert_eq!(history[14 + 4], 1);
        assert_eq!(out.len(), 14 + 4 * 2 * 5 + 1 + "https://a.example".len());
        // Table entry: length, then the UTF-16 units of the target.
        let table = 14 + 4 * 2 * 5;
        assert_eq!(out[table] as usize, "https://a.example".len());
        let uri: String = out[table + 1..]
            .iter()
            .map(|word| char::from_u32(*word as u32).unwrap())
            .collect();
        assert_eq!(uri, "https://a.example");
    }

    #[test]
    fn osc8_resets_on_hard_reset() {
        let mut s = Screen::new(6, 1);
        s.feed(b"\x1b]8;;https://a.example\x07a");
        assert_eq!(s.link_count(), 1);
        s.feed(b"\x1bc");
        assert_eq!(s.link_count(), 0);
        s.feed(b"b");
        assert_eq!(s.visible_cell(0, 0).link, 0);
    }

    #[test]
    fn osc8_link_table_is_capped() {
        let mut s = Screen::new(4, 1);
        for i in 0..(LINK_LIMIT + 4) {
            let seq = format!("\x1b]8;;https://example.com/{i}\x07x\x1b]8;;\x07");
            s.feed(seq.as_bytes());
        }
        assert_eq!(s.link_count(), LINK_LIMIT);
        // Past the cap the text is still printed, just without a link.
        assert!(!row_text(&s, 0).is_empty());
    }
}
