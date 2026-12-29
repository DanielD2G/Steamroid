# Steam host: provenance and license notice

`steamhost.cpp` (`libsteamhost.so`) is **based on `bl-steam-host`** by The412Banner, part of
Bannerlator, <https://github.com/The412Banner/Bannerlator>, which is itself modelled on
WinNative's `wn-steam-bootstrap`, <https://github.com/WinNative-Emu/WinNative>. Both are published
under **GPL-3.0**; this file is distributed under GPL-3.0-or-later as part of Steamroid. Copyright in
the original code remains with their authors and contributors.

## Modifications made in Steamroid (GPL-3.0 §5(a) statement of changes)

Date of modification: 2026-12-23.

- Rewritten as one program without arguments that carry secrets: the login arrives on stdin, states
  leave on stdout as JSON lines, and closing stdin signs out in order.
- Bound to one build of Valve's client, checked by its interface tables before anything is called.
- Reuses the credentials the client keeps from an earlier sign-in, prepares one app's information and
  ownership ticket, and cannot be read by other processes of the app.
- Not taken: launching games, cloud, depots, the in-process bridge and everything about Wine.

Valve's libraries are not part of this program nor of the app. The app downloads them from Valve.
