# Runtime and offline editing

1. In Recipe Editor use **Import Modpack** and select the launcher instance or game directory.
2. For Minecraft 1.20.1 with Forge 47.x, find `mre_companion-forge-1.20.1-0.1.4.jar` in `app/companions/forge/1.20.1` inside the desktop image, in the Full ZIP under `minecraft-mod/forge/1.20.1`, or alongside the release downloads. Verify its SHA-256 against the release manifest.
3. With Minecraft closed, move any previous Companion version out of the instance's `mods` directory and copy in the supplied JAR. Start Minecraft with Java 17 and open a world.
4. In **Runtime**, point **Session File** to `config/mre_companion/session.json` in that instance and select **Connect**. Treat the session file as a local credential.
5. Use **Synchronize & Collect Previews**, then check the **Preview Cache** tab. Use **Collect All Missing Previews** or **Resume** if needed. The counters describe persisted images separately from the recipe snapshot.
6. Save the project. Offline, open the same project and use **Open Cached Snapshot** if needed. Stored recipes and compatible saved previews remain available.

The Desktop JAR also contains the identical Companion under `companions/forge/1.20.1` for extraction. Companion installation is manual. Use the Forge JAR only with the supported Forge profile.
