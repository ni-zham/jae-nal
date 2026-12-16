# Security

## Supported versions

Only the latest commit on `main` is supported.

## What this app does that is unusual

It spawns a shell (`/system/bin/sh`) inside a PTY from the app process. That is
the same thing every Android terminal does, but it means:

- The shell runs with the app's UID, inside the app sandbox. It cannot read other
  apps' data, and it cannot escalate to root.
- No `INTERNET` permission is requested, so nothing can be exfiltrated over the
  network by the app itself.
- There is no exported component other than the launcher activity, and
  `android:allowBackup` is `false`.

## Reporting

Open a private security advisory on GitHub
(`Security` -> `Report a vulnerability`) rather than a public issue. Please
include the commit, the device/Android version, and a reproducer if the crash is
in the PTY path.
