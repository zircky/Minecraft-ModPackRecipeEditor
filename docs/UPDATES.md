# Application and Companion updates

Open **Settings → Updates** to check manually or enable automatic checks at startup and every six hours. **Stable** selects stable releases. **Preview** also includes prereleases and is the default for alpha builds. A compatible Windows update appears next to the application version.

Choose the package, review the release notes, then select **Download and install**. Downloading leaves the installed application in place. **Restart and update** confirms installation. Save the current recipe draft and project when prompted.

## Windows packages and recovery

EXE and MSI use the same per-user Windows Installer product. The updater offers them only when the current launcher is in the registered install directory and the new numeric Windows package version is higher. Packaging defaults to the three numeric fields of the application version. For a release with the same three fields but higher SemVer precedence, such as alpha to stable, set an explicitly higher `-PwindowsNativeVersion` when building the installer. Carry that numeric sequence forward in subsequent Windows releases.

Portable updates require the marker included in the new portable ZIP. Older portable distributions can move to the new format by extracting the verified ZIP to a separate directory once. An update replaces the application-owned launcher, runtime and app directories. The helper retains the previous copies in a sibling `.mre-backup-*` directory and restores them if the replacement exits during startup. Keep projects and custom data outside the owned `app` and `runtime` directories.

MSI/EXE installation failures rely on Windows Installer rollback. The Windows helper writes `update.log` alongside the verified download under `%LOCALAPPDATA%/MinecraftRecipeEditor/updates` (or the configured local data directory).

## Runtime Companion

Open **Runtime** with a project selected and use **Check Companion updates**. Selection uses the project's Minecraft and loader versions, the supported protocol and the required capabilities. Downloading can finish with the game open. Close Minecraft, then select **Install downloaded Companion**. The old JAR is backed up outside `mods`. The application refreshes the project's imported Companion metadata after installation.

## Release workflow

The **Windows release** workflow runs on manual dispatch. Its default configuration builds and checks artifacts without publishing a GitHub Release. Publishing requires dispatch from the matching release tag with **publish** enabled.

`scripts/verification/New-UpdateManifest.ps1` builds `update-manifest.json` from the packaged release inventory. The updater verifies the manifest and its asset digests against the official GitHub Releases API. The following is an illustrative manifest record.

```json
{
  "schemaVersion": 1,
  "version": "1.20.0-alpha",
  "channel": "PREVIEW",
  "artifacts": [
    {
      "kind": "COMPANION",
      "name": "mre_companion-neoforge-1.21.1-0.2.4.jar",
      "version": "0.2.4",
      "minecraft": "1.21.1",
      "loader": "NEOFORGE",
      "loaderPrefix": "21.1.",
      "loaderMinimum": "21.1.268",
      "minProtocol": 1,
      "maxProtocol": 1,
      "capabilities": ["snapshot-v1", "registries-v1", "recipes-v1"],
      "url": "https://github.com/zircky/Minecraft-ModPackRecipeEditor/releases/download/1.20.0-alpha/mre_companion-neoforge-1.21.1-0.2.4.jar",
      "bytes": 12345,
      "sha256": "0000000000000000000000000000000000000000000000000000000000000000"
    }
  ]
}
```
