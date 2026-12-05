# Runtime and offline editing

1. In Recipe Editor use **Import Modpack** and select the launcher instance or game directory.
2. Select the Companion for the imported Minecraft version and mod loader. Forge 47.x on Minecraft 1.20.1 uses Companion 0.2.0 and Java 17. NeoForge on Minecraft 1.21.1 from NeoForge 21.1.268 uses Companion 0.3.0 and Java 21.
3. Close Minecraft before installing. Use **Install Companion** in Runtime or verify the JAR against `companion-manifest.json` and copy it into the instance's `mods` directory. Start Minecraft and open a world.
4. In **Runtime**, point **Session File** to `config/mre_companion/session.json` in that instance and select **Connect**. Treat the session file as a local credential.
5. Use **Collect All Runtime Data**, then check the **Preview Cache** tab. Use **Collect All Missing Previews** or **Resume** if needed. The counters describe persisted images separately from the recipe snapshot.
6. Save the project. Offline, open the same project and use **Open Cached Snapshot** if needed. Stored recipes and compatible saved previews remain available.

The minimum Minecraft version for importing is 1.16. Runtime requires a matching Companion for the Minecraft version and mod loader.


## Recipes discovered through a serializer

Open **Recipes**, select a recipe marked as editable, and choose **Edit recipe**.
Use **+ Create** to copy an available recipe template to a new ID. Review its fields and conditions before saving.
Save checks the draft with the serializer in the synchronized Minecraft instance. After **Save Project**, the export wizard can use the validated JSON in supported formats.
Cached snapshots preserve observed fields and examples for offline editing. Choose **Save draft without export**, then **Save Project** to keep the draft offline.
Reopen the recipe and choose **Save recipe** while connected to the synchronized Minecraft instance to validate the saved draft and enable export.
An observed field or a codec key hint does not describe all valid values or the full behavior of a recipe.
