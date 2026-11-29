# Phase 32 — Windows installer upgrade to 1.4.5-alpha

## Observed incident

On 29 November 2026, Windows Application log provider `MsiInstaller` reported event 11926 for `L:\Config.Msi\1da41537.rbf` and several other rollback files. Windows Installer returned access denied while assigning file security. Event 11316 followed with error 1316, and a later installation of 1.4.4 reported success. The available MSI text log contained rollback-file errors without the full action sequence or a `Return value 3` entry. The evidence establishes the failing operation. It leaves the effective security token, exact ACL failure, and the link to error 1316 unresolved.

`L:` is fixed NTFS. The Windows Installer service was running. The diagnostic account could read the volume root ACL, and access to the protected `Config.Msi` ACL was denied. System permission diagnostics were read-only. Native Windows Installer enumeration reported the existing 1.4.4 installation in current-user unmanaged context (2). Windows Sandbox was unavailable. The local diagnostics are in `.manual-tests/phase32-upgrade/msi-events.csv` and `.manual-tests/phase32-upgrade/msi-log-excerpt.txt`.

## Verified packaging defects

- Version 1.4.4 scheduled `RemoveExistingProducts` before `CostInitialize`. Version 1.4.5 schedules it inside the MSI transaction after `InstallInitialize` and before `ProcessComponents`.
- The 1.4.4 default install directory overlapped local application data. Its WiX cleanup action recursively removed the install directory during uninstall. Clean 1.4.5 installations use `%LOCALAPPDATA%\MinecraftRecipeEditorApp` by default. The new package leaves the standard MSI file and folder removal actions enabled and removes the recursive cleanup action from its execute sequence.
- Upgrades resolve the registered install directory before costing in both UI and execute sequences. Version 1.4.5 records a version-independent directory value for future upgrades and can read the value written by 1.4.4. The legacy upgrade requires a backup confirmation because Windows Installer still calls the original 1.4.4 uninstaller. The documented procedure uses the MSI and restores legacy data from the backup.
- Both old installer formats shared the same ProductCode but had different PackageCodes. The new EXE embeds the standalone MSI byte for byte. The package stays per-user, and normal MSI handling remains responsible for files in use.

UpgradeCode for both releases is `{C9A88B06-3B35-4BF7-9513-A7CD32819CC7}`. The 1.4.4 ProductCode was `{D29BFAB6-5686-3816-8839-1F568DE340C2}`. The new ProductCode is `{2BF694C3-AFB4-31E6-82D8-3049F643DF67}`. The release keeps Forge Companion `0.1.4`, protocol `1`, and project format `1`.

## Build and package verification

- `clean build`, `test check` and `releaseWindows` passed. Gradle reported 558 tests, including 556 passed and 2 skipped. The final WiX build emitted ICE69 shortcut warnings for components in the same feature.
- The release task produced all six binaries and the manifest under `app/build/windows/artifacts/1.4.5-alpha`. SHA-256, archive integrity and Companion parity checks passed. The 1.4.4 release was restored after clean and passed all 32 entries in its original checksum file.
- Both final formats contain the same MSI with PackageCode `{98856FDE-D13C-408A-8F59-A4A409FD4957}`. Read-only Windows Installer table queries confirmed action order and the absence of the recursive uninstall action in both packages.
- Administrative extraction with `msiexec /a` to a new test directory on `L:` exited 0. The extracted Companion hash matched the release, and the existing product registration remained intact. Log `.manual-tests/phase32-upgrade/msi-admin-extract-final.log`.
- The packaged application started in Production on its bundled Java 21 and reported `1.4.5-alpha`.
- The packaged Desktop JAR reopened an isolated copy of an existing project and SQLite snapshot, showed 55,069 runtime recipes, found compatible cached previews, and saved the test copy. Log `.manual-tests/phase32-upgrade/offline-smoke.log`.

## Verification boundary

The registered host installation was used for read-only diagnostics. A Windows VM or similar isolated environment is required for the remaining matrix.

| Scenario | Result |
|---|---|
| Clean installation through EXE or MSI | Pending |
| In-place upgrade from 1.4.4, including EXE to MSI transitions | Pending. Both 1.4.5 formats share one MSI. |
| Custom directory and fixed non-system drive | Administrative extraction to a separate directory on L: passed. Regular installation remains pending. |
| Upgrade with the application running | Pending |
| Uninstall and reinstall | Pending |
| Project, snapshot and preview preservation | Application compatibility on a copy passed. Preservation through an actual MSI upgrade remains pending. |
| Embedded Companion upgrade | Payload verified across both installers and distributions. Verification during an installed upgrade remains pending. |
| Failed installation rollback | Transaction sequencing verified. Induced rollback remains pending. |

The artifact manifest records the release build commit `996c687548db69ab32ed7f3bebaf8c8c78fb01f9`.
