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
        final var options=new ArrayList<>(exporters.stream().map(RecipeExporter::format).toList());
        for(final var concrete:List.of(ExportFormat.KUBEJS_JSON,ExportFormat.KUBEJS_JAVASCRIPT)) {
            if(capabilities.exporter(concrete)==null)continue;
            candidates.put(concrete,capabilities.resolve(change,context,concrete));
            options.add(concrete);
        }
        final var supported=options.stream()
            .filter(format->candidates.get(format).supported()).toList();
        final var override=context.profile().targets().overrides().get(change.id());
        final var perRecipe=request.choices().getOrDefault(change.id(),ExportFormat.AUTO);
        final var requested=perRecipe!=ExportFormat.AUTO?perRecipe:
            override!=null&&override.format()!=ExportFormat.AUTO?override.format():request.globalFormat();
        final var preferred=context.profile().preferredFormat();
        final var alternatives=supported.stream().filter(format->format!=ExportFormat.KUBEJS
            ||!options.contains(ExportFormat.KUBEJS_JSON)).toList();
        final var choice=requested==ExportFormat.AUTO
            ?List.of(preferred,ExportFormat.DATAPACK,ExportFormat.KUBEJS,ExportFormat.CRAFTTWEAKER,
                ExportFormat.KUBEJS_JSON,ExportFormat.KUBEJS_JAVASCRIPT).stream()
                .filter(supported::contains).findFirst()
            :Optional.of(requested).filter(supported::contains);
        if(choice.isEmpty()) {
            final String reason=requested==ExportFormat.AUTO
                ?candidates.entrySet().stream().map(e->e.getKey()+": "+e.getValue().reason()).collect(Collectors.joining("\n"))
                :Optional.ofNullable(candidates.get(requested)).map(ExportCapability::reason)
                    .orElse("No adapter registered for "+requested);
            return new Resolution(requested,Optional.empty(),"",ExportCapability.unsupported(
                reason.isBlank()?"No compatible export adapter":reason),alternatives);
        }
        final var format=choice.orElseThrow();
        final String mechanism=switch(format) {
            case KUBEJS -> new KubeJsRecipeExporter().plan(change,context).mechanism().name();
            case KUBEJS_JSON -> KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name();
            case KUBEJS_JAVASCRIPT -> KubeJsRecipePlan.Mechanism.KUBEJS_JAVASCRIPT.name();
            default -> format.name();
        };
        return new Resolution(requested,choice,mechanism,candidates.get(format),alternatives);
    }
}
