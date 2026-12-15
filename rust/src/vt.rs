//! Minimal VT100/xterm screen model.
//!
//! Scope: enough of the escape-sequence language for an interactive shell
//! (bash/zsh readline, mksh, vim in simple mode, htop-lite). No scrollback,
//! no alternate screen, no mouse reporting yet. Those are the next TODOs.

pub const DEFAULT_FG: u32 = 0x00D4_D4D4;
pub const DEFAULT_BG: u32 = 0x0010_1014;

pub const ATTR_BOLD: u8 = 1 << 0;
pub const ATTR_DIM: u8 = 1 << 1;
pub const ATTR_ITALIC: u8 = 1 << 2;
pub const ATTR_UNDERLINE: u8 = 1 << 3;
pub const ATTR_REVERSE: u8 = 1 << 4;

const MAX_PARAMS: usize = 16;

#[derive(Clone, Copy)]
pub struct Cell {
    pub ch: char,
    pub fg: u32,
    pub bg: u32,
    pub attr: u8,
}

impl Cell {
    fn blank(bg: u32) -> Self {
        Cell {
            ch: ' ',
            fg: DEFAULT_FG,
            bg,
            attr: 0,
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
        };
        s.hard_reset();
        s
    }

    pub fn cursor(&self) -> (usize, usize, bool) {
        (self.cx, self.cy, self.cursor_visible)
    }

    /// Serialize the grid for the UI layer.
    ///
    /// Layout: [cols, rows, cursor_visible, cursor_x, cursor_y,
    ///          (codepoint, fg, bg, attr) * cols * rows]
    pub fn export(&self, out: &mut Vec<i32>) {
        out.push(self.cols as i32);
        out.push(self.rows as i32);
        out.push(if self.cursor_visible { 1 } else { 0 });
        out.push(self.cx as i32);
        out.push(self.cy as i32);
        for c in &self.cells {
            out.push(c.ch as u32 as i32);
            out.push(c.fg as i32);
            out.push(c.bg as i32);
            out.push(c.attr as i32);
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
        self.cols = cols;
        self.rows = rows;
        self.scroll_top = 0;
        self.scroll_bot = rows - 1;
        self.cx = self.cx.min(cols - 1);
        self.cy = self.cy.min(rows - 1);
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
                0x0a | 0x0b | 0x0c => self.linefeed(),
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
                _ => {}
            },
            State::Escape => self.escape(b),
            State::Csi => self.csi(b),
            State::Osc => {
                if b == 0x07 {
                    self.state = State::Ground;
                } else if b == 0x1b {
                    self.state = State::OscEsc;
                }
            }
            State::OscEsc => {
                self.state = if b == b'\\' {
                    State::Ground
                } else {
                    State::Osc
                };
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
            b']' => self.state = State::Osc,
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
        if self.nparams == 0
            && !self.has_param
            && matches!(b, b'?' | b'>' | b'<' | b'=')
        {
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
            b'd' => self.cy = (pn(0) - 1).min(self.rows - 1),
            b'H' | b'f' => {
                self.cy = (pn(0) - 1).min(self.rows - 1);
                self.cx = (pn(1) - 1).min(self.cols - 1);
            }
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
            b'h' | b'l' => {
                if self.private == b'?' {
                    let on = cmd == b'h';
                    for i in 0..n {
                        if params[i] == 25 {
                            self.cursor_visible = on;
                        }
                    }
                }
            }
            _ => {}
        }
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
        if self.wrap_pending {
            self.cx = 0;
            self.linefeed();
        }
        let idx = self.cy * self.cols + self.cx;
        self.cells[idx] = Cell {
            ch: c,
            fg: self.cur_fg,
            bg: self.cur_bg,
            attr: self.cur_attr,
        };
        if self.cx + 1 >= self.cols {
            self.cx = self.cols - 1;
            self.wrap_pending = true;
        } else {
            self.cx += 1;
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

    fn scroll_up(&mut self, n: usize) {
        let top = self.scroll_top;
        let bot = self.scroll_bot;
        if top >= bot || bot >= self.rows {
            return;
        }
        let n = n.min(bot - top + 1);
        let cols = self.cols;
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
            for x in 0..cols {
                self.cells[top * cols + x] = Cell::blank(self.cur_bg);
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
            _ => {
                for y in 0..self.rows {
                    self.clear_row(y);
                }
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
        for c in self.cells.iter_mut() {
            *c = Cell::blank(DEFAULT_BG);
        }
    }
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
            .map(|x| s.cells[y * s.cols + x].ch)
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
        assert_eq!(row_text(&s, 0), "beylo");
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
    fn scrolls_at_bottom() {
        let mut s = Screen::new(6, 2);
        s.feed(b"a\r\nb\r\nc");
        assert_eq!(row_text(&s, 0), "b");
        assert_eq!(row_text(&s, 1), "c");
    }

    #[test]
    fn utf8_multibyte() {
        let mut s = Screen::new(10, 2);
        s.feed("héllo→".as_bytes());
        let text = row_text(&s, 0);
        assert!(text.starts_with("héllo"));
    }

    #[test]
    fn cursor_hidden() {
        let mut s = Screen::new(10, 2);
        s.feed(b"\x1b[?25l");
        assert_eq!(s.cursor().2, false);
    }
}
