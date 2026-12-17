# Minecraft Recipe Editor

A Windows desktop editor for browsing and changing Minecraft modpack recipes. Import an instance, find a recipe, edit its ingredients or result, and export the changes as a datapack or a KubeJS file.

![Recipes workspace with navigation on the left, a searchable recipe list in the middle, and the crafting grid on the right](docs/screenshots/recipe-browser.png)

*The Recipes workspace in an earlier alpha build, showing the compact toolbar and visual crafting grid.*

## Launch on Windows x64

Download a package from [GitHub Releases](https://github.com/zircky/Minecraft-ModPackRecipeEditor/releases). Pick one of these options.

| Download | How to launch |
| --- | --- |
| **Setup EXE** or **MSI** | Run either installer, then open **Minecraft Recipe Editor** from the Start menu. |
| **Portable ZIP** | Extract the entire ZIP into a folder, then run `MinecraftRecipeEditor.exe`. Keep the `app` and `runtime` folders beside it. |

Both options include Java. This branch builds Desktop version `1.21.0-alpha`. Published packages can be older, so some controls may have different labels.

### Run from source

Install **JDK 21** and **JDK 17**, then point `JAVA_HOME` to JDK 21. The Gradle wrapper uses JDK 17 for shared Companion modules. Open PowerShell in the repository root and run the command below.

```powershell
.\gradlew.bat :app:run
```

The first run downloads Gradle and project dependencies. If Gradle reports a configuration cache error, retry with `.\gradlew.bat :app:run --no-configuration-cache`.

## Edit your first recipe

1. **Import a modpack.** Open the **⋯** menu in the top toolbar and choose **Import Modpack**. Select the folder for one Minecraft instance. For Prism Launcher, choose the individual folder inside `instances`. Wait for indexing to finish. Use **Open** to load a previously saved project JSON.
2. **Find a recipe.** Select **Recipes** in the left sidebar. Use **Search recipes** to find a result by name or ID, then select a row. The **Recipe** tab shows the inputs and outputs. Use **Raw JSON** to inspect the definition or **Source** to see where it was discovered.
3. **Change an ingredient or result.** Click an editable slot in the right pane. Search the picker by name or ID, choose the replacement, and confirm. Use **Recipe Type** to switch between supported recipe types when the selector is available.
4. **Save your changes.** Click **Save recipe** to apply the draft to the project, then click **Save** in the top toolbar to write the project JSON to disk. Keep the project file in a separate location from your modpack.

In **Items** or **Fluids**, select a resource and use **View Recipes** to find recipes that produce it or **View Uses** to find recipes that consume it. The available actions depend on the recipe type and the data collected for the instance.

## Export your changes

1. Click **Export** in the top toolbar and select the recipes in **Changes**.
2. Choose a **Root folder** for the generated files. A separate staging folder lets you inspect the files before putting them into a modpack.
3. Choose **Automatic**, **Datapack JSON**, **KubeJS JSON**, or **KubeJS JavaScript** in **Export format**. The compatible formats depend on the game version, loader, installed mods, and recipe.
4. Run **Dry Run**. Check the resolved format and **Target File** under **Export Plan**, then use **Preview** to inspect the generated contents. Confirm that you reviewed the changes and click **Export**.

## Connect Minecraft for runtime data

Static import works with Minecraft closed. For recipes registered at runtime or client-rendered item previews, install the Companion that matches your instance. Runtime builds are available for **Minecraft 1.20.1 Forge** and **Minecraft 1.21.1 NeoForge**.

1. Open **Runtime** and use **Install Companion** when available, or install the matching Companion JAR in the instance's `mods` folder.
2. Launch that instance, open a world, then select **Connect** in the editor.
3. Click **Collect All Runtime Data**. A saved snapshot and cached previews can be reused offline.

Visual editing, export, and material support vary by Minecraft version, loader, mod version, and recipe type. [Minecraft compatibility](docs/MINECRAFT_COMPATIBILITY.md)

## Documentation

- [Changelog](CHANGELOG.md)
- [Development reports](docs/reports/README.md) and [archived project documentation](docs/reports/PHASE1.md)
- [Testing](docs/reports/TESTING.md)
- [Windows build guide](docs/WINDOWS_BUILD.md) and [historical packaging notes](docs/reports/WINDOWS_PACKAGING.md)
- [Application and Companion updates](docs/UPDATES.md)
- [Release readiness archive](docs/reports/RELEASE_READINESS.md)
