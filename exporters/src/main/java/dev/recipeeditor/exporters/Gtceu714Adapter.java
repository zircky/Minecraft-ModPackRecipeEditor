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
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(Gtceu714Adapter.class);
  private final GregTechNativeJavaScript nativeBuilder = new GregTechNativeJavaScript();
  private final GregTech8Export gt8 = new GregTech8Export();

  public boolean recognizes(final RecipeChange change, final ExportContext context) {
    return gt8.recognizes(change, context) || context.definitions(change).stream().anyMatch(r -> r.type().location().map(id -> id.namespace().equals("gtceu")
        || context.gregTechSchemas().containsKey(id.toString())).orElse(false)
        || new dev.recipeeditor.integrations.gregtech.GregTechRecipeParser().verifiedRuntime(r.source(), r.type()));
  }

  public ExportCapability check(final RecipeChange change, final ExportContext context) {
    if (gt8.recognizes(change, context)) {
      try {
        gt8.script(change, context);
        return ExportCapability.supported("GT8 native builder; runtime verification is a separate operation.");
      } catch (IllegalArgumentException invalid) {
        return ExportCapability.unsupported(invalid.getMessage());
      }
    }
    if (nativeBuilder.applies(context)) return checkNative(change, context);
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
          + " existing version-specific KubeJS codec merge profile; runtime verification is a separate operation",
          Set.of(RecipeChangeType.CREATE, RecipeChangeType.UPDATE, RecipeChangeType.DELETE), properties);
    } catch (RuntimeException failure) {
      return new ExportCapability(ExportSupportStatus.UNSUPPORTED, failure.getMessage(), Set.of(), properties);
    }
  }

  private ExportCapability checkNative(final RecipeChange change, final ExportContext context) {
    try {
      final var definitions = context.definitions(change);
      if (definitions.isEmpty() || (change.type() != RecipeChangeType.DELETE && definitions.size() != 1))
        throw new IllegalArgumentException("GTCEu native export requires one unambiguous draft");
      nativeBuilder.generate(definitions.getFirst(), change.id(), change.type(), context);
      return ExportCapability.supported("GTCEu 7.5.3 native KubeJS builders; runtime verification is a separate operation.");
    } catch (IllegalArgumentException failure) {
      return ExportCapability.unsupported(failure.getMessage());
    }
  }

  boolean isNative(final ExportContext context) {
    return nativeBuilder.applies(context) || gt8.applies(context);
  }

  String generate(final RecipeChange change, final ExportContext context) {
    if (gt8.recognizes(change, context)) return gt8.script(change, context);
    if (nativeBuilder.applies(context)) {
      final var definition = context.definitions(change).getFirst();
      final String result = nativeBuilder.generate(definition, change.id(), change.type(), context);
      logger.debug("GregTech native builder generated: minecraft={}, gtceu={}, kubejs={}, recipeType={}, recipeId={}, operation={}",
          context.modpack().minecraftVersion().value(), context.modVersion("gtceu"), context.kubeJsVersion(),
          definition.type().location().orElseThrow(), change.id(), change.type());
      return result;
    }
    final var model = new GregTechRecipeMapper().map(change.replacement().getFirst());
    return new GregTechRecipeExporter().generate(model, change.id().toString(),
        change.type() != RecipeChangeType.CREATE, modernSchema(context));
  }

  boolean modernSchema(final ExportContext context) {
    return context.modVersion("gtceu").equals("8.0.0-SNAPSHOT+e24b238")
        && context.kubeJsVersion().equals("2001.6.5-build.26");
  }
}
