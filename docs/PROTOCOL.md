# Supported terminal protocol

What the core understands today, and what it deliberately ignores. Anything not
listed is parsed and dropped, never echoed to the screen as garbage.

## Control characters

| Byte | Meaning |
| --- | --- |
| `BEL` 0x07 | counts a bell, the UI vibrates once per counter bump and optionally plays a tone |
| `BS` 0x08 | cursor left, clears the pending wrap |
| `HT` 0x09 | next 8-column tab stop |
| `LF` `VT` `FF` 0x0a-0x0c | line feed, with scrollback capture on the primary screen |
| `CR` 0x0d | column 0 |
| `DEL` 0x7f | ignored, so pasted text does not move the cursor |

## CSI

| Sequence | Meaning |
| --- | --- |
| `A` `B` `C` `D` | cursor up / down / right / left |
| `E` `F` | next / previous line, column 0 |
| `G` `` ` `` `d` `H` `f` | column, row, and row/column addressing (1-based) |
| `J` `K` | erase in display / line, modes 0-2 |
| `L` `M` | insert / delete lines inside the scroll region |
| `P` `@` `X` | delete / insert / erase characters |
| `S` `T` | scroll up / down inside the region |
| `n` | device status report: `5n` answers `ESC [ 0 n`, `6n` answers `ESC [ row ; col R` |
| `r` | set scroll region (`DECSTBM`); with origin mode set, addressing becomes relative to it |
| `s` `u` | save / restore cursor |
| `m` | SGR: reset, bold, dim, italic, underline, reverse, 16 colours, 256 colours, truecolor |
| `h` `l` | `DECSET` / `DECRST`, private modes below |

## Private modes

| Mode | Meaning |
| --- | --- |
| `?1` | application cursor keys (`DECCKM`), arrows become `ESC O A`-style |
| `?6` | origin mode, cursor addressing relative to the scroll region |
| `?25` | cursor visibility |
| `?47` `?1047` `?1049` | alternate screen, restored when the app exits |
| `?1048` | save / restore cursor as part of the alt screen switch |
| `?1000` | mouse reporting on, tap becomes press + release |
| `?1002` | button-event tracking, drags are reported as motion with a button held |
| `?1003` | any-event tracking, plain moves are reported too |
| `?1006` | SGR mouse encoding (`ESC [ < b ; x ; y M`), otherwise classic X10 bytes |
| `?2004` | bracketed paste, the client wraps clipboard text in `ESC [ 200 ~` ... `ESC [ 201 ~` |

Mouse coordinates are 1-based cells. Button 0/1/2 are left/middle/right, wheel is
64 and 65, motion adds 32 to the button code, and a release in SGR encoding uses
the same button code with a lowercase `m`.

## OSC

| Sequence | Meaning |
| --- | --- |
| `OSC 0 ; t` | window and icon title |
| `OSC 2 ; t` | window title |
| `OSC 8 ; params ; uri` | start a hyperlink on every cell written until the next `OSC 8 ; ;` |
| `OSC 52 ; c ; base64` | set the system clipboard from base64 text |

Titles are sanitised (control characters stripped, trimmed) and compared before
the version counter is bumped, so a shell that re-emits the same title on every
prompt does not repaint the app bar. `OSC 52` read requests (`?`) are ignored, so
a program cannot pull the clipboard contents out of the app.

`OSC 8` targets are interned per screen (the same URI printed twice reuses one
id), capped at 64 distinct targets and 512 bytes each; past either limit the text
still prints but loses its underline. The `params` field (`id=...`) is accepted
and ignored, because interning already gives every target a stable id. Linked
cells are underlined and a tap opens them, but only for `http`, `https` and
`mailto`: `javascript:`, `file:`, `intent:`, `content:` and `data:` targets are
printed as plain text and never reach the system chooser. With mouse reporting
enabled the tap is a click for the child instead, so full-screen apps keep
working.

## Text

Characters are decoded from UTF-8 into codepoints, then assigned a cell width
from an East Asian width table:

| Width | Characters | Cells |
| --- | --- | --- |
| 0 | combining marks, zero-width joiners | none, the mark is dropped |
| 1 | Latin, Greek, Cyrillic, most symbols | one |
| 2 | CJK ideographs, Hangul, most emoji | two, the second cell is marked as a continuation |

A wide glyph that does not fit at the right margin wraps to the next line instead
of being split, and overwriting a wide glyph clears its continuation cell so no
stale half-character is left behind. Astral codepoints (emoji outside the BMP)
travel through JNI as single `int`s and are rebuilt into a string on the Kotlin
side, so they are never split into surrogate halves.

## Not implemented

| Feature | Consequence |
| --- | --- |
| Soft fonts, sixel, kitty graphics | not supported, images never appear |
| `OSC 133` prompt marks, `OSC 7` cwd reports | ignored, no shell integration |
| `OSC 10` / `OSC 11` colour queries | not answered, so programs use their own defaults |
| `DECSTBM` scroll margins with `CSI ?69` | unsupported, only the top/bottom margins apply |
| ReGIS, DRCS, double-width lines | ignored |

These are tracked in the roadmap in the README rather than pretended to work.
