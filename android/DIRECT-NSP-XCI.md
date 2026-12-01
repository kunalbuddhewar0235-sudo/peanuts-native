# Direct NSP / XCI play

The launcher can prepare a small ExeFS cache and keep the original NSP/XCI files as the source of RomFS data. It does not write a NUP file and does not copy the game's full RomFS into app storage.

## Prepare

1. In Settings → Console → Keys, import the prod.keys from your own console. Use keys compatible with the dump.
2. If you need the app's shared firmware fonts, add your firmware in Settings → Console → Firmware. Firmware is configured separately from the game dumps.
3. Keep one game's files together in a folder. A suggested layout is:

   MyGame/
     base/
       game.xci (or game.nsp)
     updates/
       update.nsp (optional; multiple versions are okay)
     dlc/
       dlc-1.nsp (optional)
       dlc-2.xci (optional)

4. Enable Android's All files access for the app, then choose Add game → Raw NSP/XCI folder (direct play; requires prod.keys) and select MyGame/.

The app scans the folder, identifies the base title, selects the highest update version it finds, and records DLC by title ID. It extracts only the selected program's ExeFS files to an app-owned cache. At launch it mounts the original base/update dumps through the native NSP/XCI reader and links the selected DLC dumps into the runtime add-on directory.

## Requirements and limits

- Use raw, readable .nsp or .xci files and your own compatible keys. The direct path currently does not accept .nsz or .xcz inputs.
- Keep the source files in the same paths after adding the game. The launcher stores their paths and checks that they still exist before launch.
- Put the base, updates and DLC for one game in the selected folder. Do not mix multiple base games in one folder. A folder named firmware/ is ignored by the scanner; configure firmware separately in Settings.
- The latest update is selected automatically. The base dump is retained as an input when present so the runtime can resolve update patches that need it.
- Direct play still requires a compatible Android game pack for the exact game build. If the app cannot find one, import a matching pack folder containing pack.tsv. The direct placeholder RomFS is not used to build a new shader pack.
- RomFS is read from the original encrypted container at runtime. The host uses the native container reader, its bounded compressed-block cache and Android file I/O; this avoids a full RomFS extraction and NUP creation, but actual loading speed depends on storage and the game's access pattern.
- The runtime must be tested on the target phone. A successful APK build or synthetic container test does not establish game compatibility, stable frame rate, or a measured performance gain.
