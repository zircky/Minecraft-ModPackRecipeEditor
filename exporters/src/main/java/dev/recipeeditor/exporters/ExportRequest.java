package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import java.util.*;
public record ExportRequest(ExportContext context,Set<ResourceLocation> selectedIds,Map<ResourceLocation,ExportFormat> choices,
        List<RecipeDefinition> unchangedCopies,ExportFormat globalFormat) {
    public ExportRequest(final ExportContext context,final Set<ResourceLocation> selectedIds,
            final Map<ResourceLocation,ExportFormat> choices,final List<RecipeDefinition> unchangedCopies) {
        this(context,selectedIds,choices,unchangedCopies,context.profile().preferredFormat());
    }
    public ExportRequest {selectedIds=Set.copyOf(selectedIds);choices=Map.copyOf(choices);unchangedCopies=List.copyOf(unchangedCopies);}
}
