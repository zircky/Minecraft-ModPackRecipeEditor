package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.RecipeProvenance;
import java.util.List;
import java.util.Optional;
public record PlannedRecipe(RecipeChange change,ExportFormat requestedFormat,Optional<ExportFormat> resolvedFormat,
                            ExportCapability capability,List<ExportFormat> alternatives,RecipeProvenance provenance,
                            String exportMode,List<String> targetFiles) {
    public PlannedRecipe {
        alternatives=List.copyOf(alternatives);
        targetFiles=List.copyOf(targetFiles);
        java.util.Objects.requireNonNull(provenance);
        if(resolvedFormat.filter(format->format==ExportFormat.AUTO).isPresent())
            throw new IllegalArgumentException("AUTO is a strategy, not a resolved format");
    }
    public ExportFormat format() {return resolvedFormat.orElseThrow();}
}
