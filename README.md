# Save Editor

Android app (32-bit and 64-bit, pure Kotlin, no native code) that edits offline games' save files without root, using Shizuku.

## Use

1. Start Shizuku (Android 11+: wireless debugging, from the Shizuku app).
2. Open Save Editor and tap "Grant Shizuku access".
3. Browse to `Android/data/<game package>/files` (use the filter box to find the package).
4. Tap a save file. Type the current value (e.g. your coins) and tap Find.
5. Tap a match, type the new value, then tap Save.

- Text files (JSON, XML, plain text): search text, edit one match or replace all.
- Binary files: pick Int32 / Int64 / Float / Double, search, edit one match or set all.
- First save creates `<file>.bak` (the untouched original). Restore copies it back.

## Limits

- Only files the shell user can reach (`/sdcard/...`). Not `/data/data/<game>`.
- Encrypted or obfuscated saves will not show your value.
- Games that sync saves online may overwrite your edit.
- Max file size 16 MB.

## Build

- GitHub: push this folder to a repo. Actions tab > "Build APK" > download the `SaveEditor-debug-apk` artifact.
- Android Studio: open the folder, Build > Build APK(s).
