# Supported terminal protocol

What the core understands today, and what it deliberately ignores. Anything not
listed is parsed and dropped, never echoed to the screen as garbage.

## Control characters

| Byte | Meaning |
| --- | --- |
| `BEL` 0x07 | counts a bell, the UI vibrates once per counter bump |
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
| `r` | set scroll region (`DECSTBM`) |
| `s` `u` | save / restore cursor |
| `m` | SGR: reset, bold, dim, italic, underline, reverse, 16 colours, 256 colours, truecolor |
| `h` `l` | `DECSET` / `DECRST`, private modes below |

## Private modes

| Mode | Meaning |
| --- | --- |
| `?1` | application cursor keys (`DECCKM`), arrows become `ESC O A`-style |
| `?25` | cursor visibility |
| `?47` `?1047` `?1049` | alternate screen, restored when the app exits |
| `?1048` | save / restore cursor as part of the alt screen switch |
| `?1000` `?1002` `?1003` | mouse reporting on, tap becomes press + release |
| `?1006` | SGR mouse encoding, otherwise classic X10 bytes |
| `?2004` | bracketed paste, the client wraps clipboard text in `ESC [ 200 ~` ... `ESC [ 201 ~` |

## OSC

| Sequence | Meaning |
| --- | --- |
| `OSC 0 ; t` | window and icon title |
| `OSC 2 ; t` | window title |

Titles are sanitised (control characters stripped, trimmed) and compared before
the version counter is bumped, so a shell that re-emits the same title on every
prompt does not repaint the app bar.

## Not implemented

| Feature | Consequence |
| --- | --- |
| `CSI 6n` device status report | programs that ask for the cursor position get no answer |
| Mouse motion reporting (`?1002` drag) | drag inside `htop` does not move a selection |
| `OSC 52` clipboard, `OSC 8` hyperlinks | copy/paste goes through the App bar only |
| Wide characters and emoji outside the BMP | rendered as `?`, one cell per codepoint |
| Soft fonts, sixel, kitty graphics | not supported, images never appear |
| `DECSTBM` origin mode (`?6`) | addressing is always absolute |

These are tracked in the roadmap in the README rather than pretended to work.
