package dev.recipeeditor.ui;

public enum NavigationSection {
  PROJECTS("Projects", "No project open", "Use Import Modpack to select an existing Minecraft instance."),
  MODS("Mods", "No mods loaded", "Use Import Modpack to load installed mods."),
  ITEMS("Items", "No items loaded", "Import a Minecraft instance to index static resource candidates."),
  FLUIDS("Fluids", "No fluid references indexed", "Only explicit fluid tag references are indexed. Programmatic registrations may be absent."),
  CHEMICALS("Chemicals", "No chemical registry", "Synchronize a Companion snapshot with chemical registry and tag data."),
  MATERIALS("Materials", "Runtime Companion required", "Synchronize a materials-v1 snapshot from a supported GregTech runtime to inspect actual materials and registered forms."),
  RECIPES("Recipes", "No recipes loaded", "Import a Minecraft instance to discover recipes for its format."),
  RUNTIME("Runtime", "No runtime connection", "Connect to the read-only Minecraft Companion and collect a complete snapshot."),
  ANALYZER("Analyzer", "Analyzer workspace unavailable", "Analysis services are implemented, but this screen is not connected yet. Recipe browsing and editing are available in Recipes."),
  SETTINGS("Settings", "No settings available yet", "Application preferences will be added in a later phase.");

  private final String title;
  private final String emptyTitle;
  private final String description;

  NavigationSection(final String title, final String emptyTitle, final String description) {
    this.title = title;
    this.emptyTitle = emptyTitle;
    this.description = description;
  }

  public String title() {
    return title;
  }

  public String emptyTitle() {
    return emptyTitle;
  }

  public String description() {
    return description;
  }
}
