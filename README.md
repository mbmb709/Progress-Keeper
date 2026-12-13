# Duo Editor 100K • Beta 6

Windows x64 and Android 32/64, Geometry Dash 2.2091 and Geode 6. Use Beta 6 on every device. The private download includes the server URL. Keep it among trusted friends. The public source build requires a configured Server URL.

## Invite by name

1. Set a preferred username before your first connection. Open DUO in My Levels or the editor. Your registered Duo name appears at the top. It is fixed to your local identity on that server. If the name was taken, use the displayed suffix. These are independent usernames, not verified GD accounts.
2. Host a copy with DUO > Start Sharing. In DUO > Invite, enter a registered name, then select Viewer, Editor or Admin. Only hosts can add admins. Codes remain available via Invite by code.
3. Your friend opens DUO > Shared with Me, chooses the level and joins. Reopen DUO to refresh. Use a new empty level if joining from the editor.

## Cloud saves

The server commits accepted object edits, title, description, song identifiers and access rights to persistent storage. My Levels lists your hosted copies. Use Leave to exit. Stop sharing removes guest access and replaces invitation codes. Your copy remains in My Levels, locked to new code entries until you choose Unlock. Existing Beta 5 rooms were temporary. Start a new room using your saved local copy.

Save local before leaving. Wait for synchronization and deselect objects before exiting. Undo history is cleared after remote deletions. Avoid concurrent edits to the same object. Global color channels and all local level options are not backed up. Losing local mod data can lose account access. Do not remove your Geode save folder or share recovery files. No cross-device login.

## Positions

The colored plus indicates each player's camera center. Arrows point to off-screen collaborators. Brackets indicate one selected object. People also lists camera coordinates. Disable camera and selection sharing in settings to hide your own markers and stop showing others. Updates pause during playtesting.

## Limits

Up to 100000 objects, 16 participants per level, 4 active cloud levels and 100 stored levels per server. The server limits requests to 16 MiB and level history to 24 MiB or 350000 changes. Keep local copies. Availability depends on server storage and hosting credits.

## Self-hosting

Run server/duo.js with Bun, one instance and a persistent writable volume mounted at /data. Set DUO_KEY to a long random secret of at least 24 URL-safe characters. Use HTTPS and configure the mod with the origin followed by a slash and the private key. The server uses SQLite. Run python server/testcloud.py with Bun available to test against a disposable directory. server.py and Start-LAN.bat are legacy clients' relay only.
