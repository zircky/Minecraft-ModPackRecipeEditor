# Installation

## Windows x64

- **EXE**. Run `MinecraftRecipeEditor-1.4.5-alpha-Setup.exe`. Follow the current-user installer and launch Minecraft Recipe Editor from the Start menu.
- **MSI**. Open `MinecraftRecipeEditor-1.4.5-alpha.msi` with Windows Installer. The EXE and MSI are alternative installers for the same product. Windows Installed Apps supports uninstall.
- **Portable**. Extract the entire Portable ZIP into its own directory. Open `MinecraftRecipeEditor.exe` inside the extracted folder. Keep `app` and `runtime` alongside the launcher.

These three Windows formats include the Java 21 runtime. Clean installations default to `%LOCALAPPDATA%\Programs\MinecraftRecipeEditor` and offer a folder chooser. Choose a folder writable by your Windows account on a local drive. Settings live under `%APPDATA%\MinecraftRecipeEditor` and logs, caches, and snapshots under `%LOCALAPPDATA%\MinecraftRecipeEditor`. Project JSON files go to the location you select.

## Upgrading from 1.4.4

Close Minecraft Recipe Editor. The 1.4.4 uninstaller recursively removes its installation directory, which can contain local data or projects. Before upgrading, copy your local and roaming application data and any projects or exports inside the old installation directory to a location outside that directory. For a default 1.4.4 installation, the local data is inside the installation directory. Keep the backup until you have opened the upgraded application and checked your data.

Run the MSI with confirmation that the backup exists. Windows Installer uses the existing installation directory even if the folder chooser is changed.

```powershell
msiexec.exe /i ".\MinecraftRecipeEditor-1.4.5-alpha.msi" MRE_LEGACY_DATA_BACKED_UP=1 /L*V "$env:TEMP\MRE-upgrade.log"
```

After setup succeeds, restore any removed data folders and projects from your backup. Do not copy old application binaries over the new ones. If an earlier installation is detected but its registered path is unavailable, setup stops before removing it. For access denied errors on `Config.Msi`, keep the verbose log for troubleshooting.

## Java launch

Keep the Desktop JAR alongside its `lib` directory from the release or the `java` directory of the Full ZIP. Use Java 21.

```powershell
java -jar .\MinecraftRecipeEditor-1.4.5-alpha.jar
```

The manifest resolves the libraries from `lib` relative to the JAR. The Windows launchers include the runtime and JavaFX dependencies.

## Verify the download

Compare the resulting SHA-256 with the matching entry in `SHA256SUMS.txt`.

```powershell
Get-FileHash -Algorithm SHA256 .\MinecraftRecipeEditor-1.4.5-alpha-Portable.zip
```
