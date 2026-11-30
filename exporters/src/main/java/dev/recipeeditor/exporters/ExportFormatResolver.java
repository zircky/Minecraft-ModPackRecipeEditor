package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.RecipeChange;
import java.util.*;
import java.util.stream.Collectors;

final class ExportFormatResolver {
    record Resolution(ExportFormat requested, Optional<ExportFormat> resolved, String mechanism,
                      ExportCapability capability, List<ExportFormat> alternatives) {}

    private final ExportCapabilityResolver capabilities;
    private final List<RecipeExporter> exporters;

    ExportFormatResolver(final List<RecipeExporter> exporters) {
        this.exporters=List.copyOf(exporters);
        capabilities=new ExportCapabilityResolver(exporters);
    }

    Resolution resolve(final RecipeChange change,final ExportRequest request) {
        final var context=request.context();
        final var candidates=new EnumMap<ExportFormat,ExportCapability>(ExportFormat.class);
        exporters.forEach(exporter->candidates.put(exporter.format(),capabilities.resolve(change,context,exporter.format())));
        final var supported=exporters.stream().map(RecipeExporter::format)
            .filter(format->candidates.get(format).supported()).toList();
        final var override=context.profile().targets().overrides().get(change.id());
        final var preferred=override!=null&&override.format()!=ExportFormat.AUTO?override.format():context.profile().preferredFormat();
        final var requested=request.choices().getOrDefault(change.id(),preferred);
        final var choice=requested==ExportFormat.AUTO
            ?List.of(ExportFormat.DATAPACK,ExportFormat.KUBEJS,ExportFormat.CRAFTTWEAKER).stream()
                .filter(supported::contains).findFirst()
            :Optional.of(requested).filter(supported::contains);
        if(choice.isEmpty()) {
            final String reason=requested==ExportFormat.AUTO
                ?candidates.entrySet().stream().map(e->e.getKey()+": "+e.getValue().reason()).collect(Collectors.joining("\n"))
                :Optional.ofNullable(candidates.get(requested)).map(ExportCapability::reason)
                    .orElse("No adapter registered for "+requested);
            return new Resolution(requested,Optional.empty(),"",ExportCapability.unsupported(
                reason.isBlank()?"No compatible export adapter":reason),supported);
        }
        final var format=choice.orElseThrow();
        final String mechanism=format==ExportFormat.KUBEJS
            ? new KubeJsRecipeExporter().plan(change,context).mechanism().name():format.name();
        return new Resolution(requested,choice,mechanism,candidates.get(format),supported);
    }
}
