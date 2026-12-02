package dev.recipeeditor.exporters;

import dev.recipeeditor.integrations.gregtech.GregTechRecipeExporter;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/**
 * Phase 5 adapter entry point retained; Phase 7 owns the typed codec profile.
 */
public final class Gtceu714Adapter {
  public boolean recognizes(final RecipeChange change, final ExportContext context) {
    return context.definitions(change).stream().anyMatch(r -> r.type().location().map(id -> id.namespace().equals("gtceu")
        || context.gregTechSchemas().containsKey(id.toString())).orElse(false));
  }

  public ExportCapability check(final RecipeChange change, final ExportContext context) {
    final boolean legacy = context.modVersion("gtceu").equals("7.1.4") && context.kubeJsVersion().equals("2001.6.4-build.120");
    final boolean modern = modernSchema(context);
    if (!legacy && !modern) {
      final var types = context.definitions(change).stream().map(recipe -> recipe.type().location()
          .map(id -> id + "=" + context.gregTechSchemas().getOrDefault(id.toString(), "NOT CAPTURED"))
          .orElse("UNKNOWN")).distinct().toList();
      return ExportCapability.unsupported("No verified GTCEu codec-to-KubeJS round trip for GTCEu "
          + context.modVersion("gtceu") + " / KubeJS " + context.kubeJsVersion() + ". Schema evidence: " + types);
    }
    final var properties = new LinkedHashMap<String, ExportSupportStatus>();
    for (final String name : List.of("Recipe Type", "Item Inputs", "Item Outputs", "Fluid Inputs", "Fluid Outputs", "EU/t", "Duration", "Chance Outputs", "Non-Consumable Inputs"))
      properties.put(name, ExportSupportStatus.SUPPORTED);
    for (final String name : List.of("Recipe Conditions", "Research Requirements", "Additional Properties"))
      properties.put(name, ExportSupportStatus.UNSUPPORTED);
    if (modern) properties.put("Recipe Conditions", ExportSupportStatus.PARTIALLY_SUPPORTED);
    try {
      if (context.definitions(change).isEmpty()) throw new IllegalArgumentException("No GT definition");
      for (final var definition : context.definitions(change)) {
        final var model = new GregTechRecipeMapper().map(definition);
        final String observed = context.gregTechSchemas().get(model.recipeType().toString());
        if (!context.stagingKubeJs() && ("ABSENT".equals(observed) || (legacy && !context.gregTechSchemas().isEmpty()
            && !"OBSERVED".equals(observed))))
          throw new IllegalArgumentException("KubeJS schema not confirmed for " + model.recipeType());
        final var unsupported = new GregTechRecipeExporter().unsupported(model, modern);
        if (!unsupported.isEmpty()) throw new IllegalArgumentException(unsupported.toString());
      }
      return new ExportCapability(ExportSupportStatus.SUPPORTED, "GTCEu " + context.modVersion("gtceu")
          + " checked codec profile via GT KubeJS schema factory; runtime verification is a separate operation",
          Set.of(RecipeChangeType.CREATE, RecipeChangeType.UPDATE, RecipeChangeType.DELETE), properties);
    } catch (RuntimeException failure) {
      return new ExportCapability(ExportSupportStatus.UNSUPPORTED, failure.getMessage(), Set.of(), properties);
    }
  }

  boolean modernSchema(final ExportContext context) {
    return Set.of("7.5.3", "8.0.0-SNAPSHOT+e24b238").contains(context.modVersion("gtceu"))
        && context.kubeJsVersion().equals("2001.6.5-build.26");
  }
}
