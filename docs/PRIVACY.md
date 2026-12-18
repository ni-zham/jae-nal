# Privacy

jae-nal collects nothing. There is no analytics SDK, no crash reporter, no
advertising library and no network code at all. The manifest does not request
`android.permission.INTERNET`.

The three permissions it does declare are all local:

| Permission | Why |
| --- | --- |
| `FOREGROUND_SERVICE` | keeps the shells running while the app is in the background |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Android 14+ wants a declared type for that service; a terminal session has no better fit |
| `POST_NOTIFICATIONS` | Android 13+ hides the service notification without it, and that notification is how a detached session is found again |

## What leaves the device

Nothing. The shell, the PTY, the screen model and the clipboard hand-off all run
inside the app process. The only network traffic a user can create is what they
type into the shell themselves (`ping`, `curl`, `ssh`), and that is the userland
talking, not the terminal.

## Clipboard

Two paths use the clipboard, both local to the device:

| Path | Direction | Trigger |
| --- | --- | --- |
| Top bar `Paste` | system clipboard to PTY | explicit tap |
| Selection bar `Copy` | selection to system clipboard | explicit tap |
| `OSC 52` set | child output to system clipboard | the program running in the terminal |

`OSC 52` reads are ignored on purpose, so a remote program cannot pull the
clipboard out of the app. The app never logs clipboard contents.

## Links

`OSC 8` targets come from whatever the program in the terminal printed. The app
only ever hands `http`, `https` and `mailto` targets to the system, and only when
the user taps the cell; everything else (`javascript:`, `file:`, `intent:`,
`content:`, `data:`) is drawn as plain text and never opened. Opening a link is
an ordinary `ACTION_VIEW` intent, so the browser or mail app the user already
chose handles it, and the terminal learns nothing from the result.

## Data stored on the device

| Location | Content | Removed when |
| --- | --- | --- |
| `SharedPreferences` `jaenal.prefs` | font size (float), font family name, bell on/off | app is uninstalled or its data cleared |
| app `filesDir` | the shell's `HOME`, written by the shell itself | app is uninstalled or its data cleared |

No account, no identifier, no contact list, no location.

## Play Store data safety answers

| Question | Answer |
| --- | --- |
| Does your app collect or share any of the required user data types? | No |
| Is all user data encrypted in transit? | Not applicable, no data is transmitted |
| Do you provide a way for users to request data deletion? | Not applicable, nothing is stored off-device |

## Reporting a privacy problem

Open an issue with the `security` label or follow `SECURITY.md` for anything that
should not be public yet.
