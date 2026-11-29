# Installation

## Windows x64

- **EXE**. Run `MinecraftRecipeEditor-1.4.4-alpha-Setup.exe`. Follow the current-user installer and launch Minecraft Recipe Editor from the Start menu.
- **MSI**. Open `MinecraftRecipeEditor-1.4.4-alpha.msi` with Windows Installer. The EXE and MSI are alternative installers for the same product. Windows Installed Apps supports uninstall.
- **Portable**. Extract the entire Portable ZIP into its own directory. Open `MinecraftRecipeEditor.exe` inside the extracted folder. Keep `app` and `runtime` alongside the launcher.

These three Windows formats include the Java 21 runtime. The application stores settings under `%APPDATA%\MinecraftRecipeEditor` and logs, cache, and snapshots under `%LOCALAPPDATA%\MinecraftRecipeEditor`. Project JSON files go to the location you select. Uninstall and upgrades manage application files. The data locations are separate from the installation directory.

## Java launch

Keep the Desktop JAR alongside its `lib` directory from the release or the `java` directory of the Full ZIP. Use Java 21.

```powershell
java -jar .\MinecraftRecipeEditor-1.4.4-alpha.jar
```

The manifest resolves the libraries from `lib` relative to the JAR. The Windows launchers include the runtime and JavaFX dependencies.

## Verify the download

Compare the resulting SHA-256 with the matching entry in `SHA256SUMS.txt`.

```powershell
Get-FileHash -Algorithm SHA256 .\MinecraftRecipeEditor-1.4.4-alpha-Portable.zip
```
