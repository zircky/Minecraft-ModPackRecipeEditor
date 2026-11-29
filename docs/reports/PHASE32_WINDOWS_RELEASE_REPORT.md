# Phase 32 — Windows x64 release verification

Desktop version `1.4.4-alpha`. Forge Companion `0.1.4` for Minecraft `1.20.1` and Forge `47.x`. Companion protocol `1` and project format `1`.

The release was built on branch `release/1.4.4-alpha` from commit `3ea819d44933eedd60e27a4a978e599cd29db3da`. The manifest and Companion metadata record that Git revision. The build used Temurin JDK 21.0.10+7 for the desktop application, Temurin JDK 17.0.18 for the reobfuscated Forge JAR, and WiX 3.14.1.8722 for the installers.

## Rebuild

```powershell
.\gradlew.bat clean releaseWindows '-PwixHome=C:\path\to\wix314'
```

Set `wixHome` to the directory containing WiX `candle.exe` and `light.exe`. The release task produces the six artifacts, supporting files, manifest, and checksums under `app/build/windows/artifacts/1.4.4-alpha`. The Desktop JAR requires its sibling `lib` directory and Java 21.

## Artifacts

| Artifact | Version | Bytes | SHA-256 | Result |
|---|---|---:|---|---|
| `MinecraftRecipeEditor-1.4.4-alpha-Setup.exe` | 1.4.4-alpha | 78149632 | `a3c0734ac4a9c9a89226ca549095bc46b1f3e7923fe95fe7ca45938c4fb192d3` | x64 Windows installer and embedded MSI payload verified |
| `MinecraftRecipeEditor-1.4.4-alpha.msi` | 1.4.4-alpha | 77573407 | `3b7bc386b2d28deb962ed2c7a59411d29c55b0ec13327551f8f7e84a85c31405` | Installer database and payload verified |
| `MinecraftRecipeEditor-1.4.4-alpha-Portable.zip` | 1.4.4-alpha | 76266531 | `4deb152987b71b26de6d2030721d83111efec6e4201103ef7bab6902c4e153fa` | ZIP verified and bundled launcher run |
| `MinecraftRecipeEditor-1.4.4-alpha.jar` | 1.4.4-alpha | 222401 | `f5324b841c9dbf8d1e9ba13eadad5cd04ba435c6912e5dac22a06da03f269240` | JAR verified and run with the distributed dependencies |
| `mre_companion-forge-1.20.1-0.1.4.jar` | 0.1.4 | 171409 | `f780220a916328f6df655e39c334cc49980266cdc734bccd8da087b2ae12ec96` | Reobfuscated JAR, metadata and bundling verified |
| `MinecraftRecipeEditor-1.4.4-alpha-Full.zip` | 1.4.4-alpha | 258361703 | `1f9b6449dfee880a6e49002756ef9a87f17667504ef435dd360b3d3e65838259` | ZIP integrity and contents verified |

## Verification

- `clean`, `build`, `test check` and `releaseWindows` completed successfully with cached Gradle dependencies. JUnit reported 558 tests, 556 passed and 2 skipped, with zero failures or errors.
- All reported sizes and hashes matched `release-manifest.json` and `SHA256SUMS.txt`. CRC checks passed for both ZIPs and both JARs. Archive checks covered development files, local snapshots, preview caches, logs, secrets and private PrismLauncher paths.
- Both installer databases use Windows x64 and the numeric product version `1.4.4`, with `1.4.4-alpha` in the package description. Both contain Desktop and Start Menu shortcuts. Companion SHA-256 matched in both installer payloads, both ZIPs and the Desktop JAR.
- The extracted Portable launcher started in Production with its embedded Java 21, with no external Java on PATH. The window displayed `1.4.4-alpha`. The standalone `java -jar` command also started in Production.
- A smoke harness using the packaged Desktop JAR opened an isolated copy of an existing project and exercised all nine navigation sections. The normal project-open flow loaded an existing SQLite snapshot with 55,069 recipes while offline, and Recipes showed 55,069 rows. Save Project updated the isolated copy. Open Logs Folder dispatched the expected logs path to the harness callback. The portable launcher opened the native Open Project dialog, with file selection verified separately through the packaged project-open flow.

## Remaining checks

- A safe installer test environment was unavailable. Installation, upgrade and removal were untested.
- The release Companion was built and verified structurally. No running endpoint with this build ID was available for authentication, capability negotiation, collection, preview rendering or saving a new snapshot. Offline replay used an existing snapshot.
- The installers are unsigned. The distribution contains third-party notices and runtime licenses. A project-level distribution license still requires an owner decision.
