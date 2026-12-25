package dev.recipeeditor.integrations.gregtech;

import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.api.*;

import java.util.List;
import java.util.Map;

public final class GregTechIntegration implements ModIntegration {
  @Override
  public String modId() {
    return "gtceu";
  }

  public boolean canEdit(IntegrationContext context, dev.recipeeditor.recipeengine.RecipeDefinition recipe) {
    if (capabilities(context).enabled("Visual Editing")) return true;
    if (!context.mods().containsKey(modId())) return false;
    var base = new dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase();
    String type = recipe.type().displayId();
    if (GregTech8Profile.platform(context))
      return base.matches(recipe.source(), GregTech8Profile.RUNTIME_ADAPTER, type, type)
          || new GregTech8Profile().matches(context) && new GregTech8Profile().matchesDraft(recipe.source(), type);
    return context.loader() == ModLoaderType.FORGE && context.minecraftVersion().equals("1.20.1")
        && base.matches(recipe.source(), "gtceu-runtime-codec", type, "gtceu:machine");
  }

  @Override
  public IntegrationCapabilities capabilities(final IntegrationContext context) {
    if (!context.mods().containsKey(modId())) return unavailable(SupportLevel.UNSUPPORTED, "GTCEu is not installed");
    if (new GregTech8Profile().matches(context) && GregTech8Profile.VERSION.equals(context.mods().get(modId())))
      return new IntegrationCapabilities(SupportLevel.PARTIALLY_SUPPORTED, "gtceu-8/d49b430",
          Map.of("Runtime Extraction", SupportLevel.PARTIALLY_SUPPORTED, "Recipe Mapping", SupportLevel.PARTIALLY_SUPPORTED,
              "Visual Editing", SupportLevel.SUPPORTED,
              "KubeJS Export", GregTech8Profile.KUBEJS.equals(context.mods().get("kubejs"))
                  ? SupportLevel.PARTIALLY_SUPPORTED : SupportLevel.UNSUPPORTED),
          List.of("GT8 recipe editing uses complete runtime machine definitions and observed slot limits."));
    if (context.minecraftVersion().equals("1.21.1") && context.loader() == ModLoaderType.NEOFORGE)
      return new IntegrationCapabilities(SupportLevel.PARTIALLY_SUPPORTED, "gtceu/observed-neoforge-codec",
          Map.of("Runtime Extraction", SupportLevel.PARTIALLY_SUPPORTED, "Recipe Mapping", SupportLevel.PARTIALLY_SUPPORTED,
              "Visual Editing", SupportLevel.UNSUPPORTED, "KubeJS Export", SupportLevel.UNSUPPORTED),
          List.of("Captured machine codecs can be inspected and grouped offline.",
              "Editing requires complete machine codec evidence. Native scripting requires a verified build."));
    if (!context.minecraftVersion().equals("1.20.1") || context.loader() != ModLoaderType.FORGE)
      return unavailable(SupportLevel.UNSUPPORTED, "No verified GregTech authoring profile for this Minecraft and loader combination");
    try {
      final var version = ModVersion.parse(context.mods().get(modId()));
      if (version.release(7, 5, 3))
        return new IntegrationCapabilities(SupportLevel.PARTIALLY_SUPPORTED, "gtceu-7.5.3/codec-draft",
            Map.of("Runtime Extraction", SupportLevel.PARTIALLY_SUPPORTED,
                "Recipe Mapping", SupportLevel.PARTIALLY_SUPPORTED, "Visual Editing", SupportLevel.SUPPORTED,
                "KubeJS Export", SupportLevel.UNSUPPORTED),
            List.of("Only complete, unambiguous runtime codec payloads can become local drafts.",
                "KubeJS export and machine migration require separately verified profiles."));
      if (!version.release(7, 1, 4)) {
        final String build = version.build().isEmpty() ? "no build identity" : "build=" + version.build();
        return unavailable(SupportLevel.UNKNOWN, "Unverified GTCEu ABI/schema: " + context.mods().get(modId()) + " (" + build + "). Only complete machine codec observations can be edited. Native scripting requires a verified build.");
      }
      return new IntegrationCapabilities(SupportLevel.SUPPORTED, "gtceu-7.1.4/v2",
          Map.of("Runtime Extraction", SupportLevel.PARTIALLY_SUPPORTED, "Recipe Mapping", SupportLevel.SUPPORTED,
              "Visual Editing", SupportLevel.SUPPORTED, "KubeJS Export", "2001.6.4-build.120".equals(context.mods().get("kubejs")) ? SupportLevel.PARTIALLY_SUPPORTED : SupportLevel.UNSUPPORTED,
              "Datapack Export", SupportLevel.UNSUPPORTED, "CraftTweaker Export", SupportLevel.UNSUPPORTED),
          List.of("Per-recipe validation/export checks remain required. Machine slot limits need runtime evidence; unknown properties are preserved but block export.",
              "KubeJS dependency/version is checked separately by the exporter. Runtime state is not original source JSON."));
    } catch (IllegalArgumentException unknown) {
      return unavailable(SupportLevel.UNKNOWN, unknown.getMessage());
    }
  }

  private IntegrationCapabilities unavailable(final SupportLevel level, final String message) {
    return new IntegrationCapabilities(level, "gtceu-7.1.4/v2", Map.of(), List.of(message));
  }
}
