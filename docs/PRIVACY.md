# Privacy

jae-nal collects nothing. There is no analytics SDK, no crash reporter, no
advertising library and no network code at all: the manifest requests no
permissions, including `android.permission.INTERNET`.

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

## Data stored on the device

| Location | Content | Removed when |
| --- | --- | --- |
| `SharedPreferences` `jaenal.prefs` | font size (one float) | app is uninstalled or its data cleared |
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
