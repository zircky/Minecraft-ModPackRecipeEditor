# Minecraft Recipe Editor 1.4.5-alpha

Windows x64 evaluation build with bundled Java 21 and Forge Companion 0.1.4 for Minecraft 1.20.1.

- Windows installers use the registered directory for upgrades. New installations default to a program directory separate from user data.
- The 1.4.4 installer can recursively remove its installation directory. Follow the backup and MSI upgrade procedure in INSTALLATION.md before upgrading from that version.
- Runtime snapshots and offline browsing or editing of supported recipes.
- GregTech recipe layouts with machine properties, integrated circuits and chance overlays.
- Grouped recipe browsing and JEI/EMI-style pagination.
- Persistent item previews and filtering by installed mods.
- Faster recipe preparation, background filtering and search, and lazy loading of recipe details.
- Preview collection retains its checkpoint when a compatible Companion connection drops.
- Developer Console is available through the development launch mode.

## Known issues

- Full catalog preparation can take several seconds. Visible previews depend on the locally collected images and supported static models.
- Companion requires Windows or another environment capable of running the supported Minecraft/Forge client. Individual mods and rendering contexts can affect capture.
- This is an unsigned evaluation build. See the distribution notice for licensing and readiness.
