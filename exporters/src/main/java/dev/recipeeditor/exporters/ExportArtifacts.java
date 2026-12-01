package dev.recipeeditor.exporters;

import dev.recipeeditor.core.io.SafeFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Routes complete artifacts from the existing format adapters to validated destinations. */
final class ExportArtifacts {
    private final org.slf4j.Logger logger=org.slf4j.LoggerFactory.getLogger(ExportArtifacts.class);
    private final ExportCapabilityResolver adapters;

    ExportArtifacts(final List<RecipeExporter> adapters) {
        this.adapters=new ExportCapabilityResolver(adapters);
    }

    void generate(final List<PlannedRecipe> recipes, final ExportContext context,
                  final Map<String,String> files, final List<ExportDiagnostic> diagnostics) {
        final var byDestination=recipes.stream().filter(row->!row.targetFiles().isEmpty())
            .collect(Collectors.groupingBy(row->row.targetFiles().getFirst(),TreeMap::new,Collectors.toList()));
        for(final var group:byDestination.entrySet()) {
            final var rows=group.getValue();
            final var first=rows.getFirst();
            if(rows.size()>1&&(group.getKey().endsWith(".json")||rows.stream().anyMatch(row->
                    !row.exportMode().equals(first.exportMode())))) {
                diagnostics.add(error(group.getKey(),rows,"Conflicting recipes for one target file"));
            }
        }
        if(!diagnostics.isEmpty()&&diagnostics.stream().anyMatch(d->d.level()==ExportDiagnostic.Level.ERROR))return;
        for(final var format:ExportFormat.values()) {
            final var rows=recipes.stream().filter(row->!row.targetFiles().isEmpty()&&artifactFormat(row)==format).toList();
            if(rows.isEmpty())continue;
            try {
                final var adapter=adapters.exporter(format);
                if(adapter.format()!=format)throw new IllegalArgumentException("Adapter does not implement "+format);
                logger.debug("Export adapter selected: {} for {}",adapter.getClass().getSimpleName(),format);
                route(adapter,rows,context,files);
            } catch(java.util.concurrent.CancellationException cancelled) {
                throw cancelled;
            } catch(RuntimeException invalid) {
                diagnostics.add(error("",rows,"Artifact generation failed: "+invalid.getMessage()));
            }
        }
    }

    private ExportFormat artifactFormat(final PlannedRecipe row) {
        if(row.format()!=ExportFormat.KUBEJS)return row.format();
        final var exact=concreteFormat(row);
        return adapters.exporter(exact)==null?row.format():exact;
    }

    static ExportFormat concreteFormat(final PlannedRecipe row) {
        return switch(row.exportMode()) {
            case "KUBEJS_DATA" -> ExportFormat.KUBEJS_JSON;
            case "KUBEJS_JAVASCRIPT" -> ExportFormat.KUBEJS_JAVASCRIPT;
            default -> row.format();
        };
    }

    static ExportFormat pathFormat(final String path) {
        if(path.endsWith(".js"))return ExportFormat.KUBEJS_JAVASCRIPT;
        if(path.endsWith(".zs"))return ExportFormat.CRAFTTWEAKER;
        if(path.startsWith("kubejs/data/")&&path.endsWith(".json"))return ExportFormat.KUBEJS_JSON;
        return ExportFormat.DATAPACK;
    }

    private void route(final RecipeExporter adapter,final List<PlannedRecipe> rows,final ExportContext context,
                       final Map<String,String> files) {
        final var resolver=new ExportTargetResolver();
        final var json=rows.stream().filter(row->row.targetFiles().getFirst().endsWith(".json")).toList();
        if(!json.isEmpty()) {
            final var generated=adapter.generate(json.stream().map(PlannedRecipe::change).toList(),context);
            final var metadata=new TreeSet<String>();
            for(final var row:json) {
                SafeFiles.checkCancelled();
                final String target=row.targetFiles().getFirst();
                final String legacy=resolver.defaultPath(context.profile(),row.change().id(),row.format(),true);
                add(files,target,generated.get(legacy));
                if(row.format()==ExportFormat.DATAPACK) {
                    final String identity=new RecipeDataPathResolver().resolve(context.profile().minecraftVersion(),row.change().id());
                    metadata.add(target.substring(0,target.length()-identity.length())+"pack.mcmeta");
                }
            }
            final String defaultMetadata=ExportTargetResolver.DEFAULT_DATAPACK+"/pack.mcmeta";
            for(final var path:metadata)add(files,path,generated.get(defaultMetadata));
        }
        final var scripts=rows.stream().filter(row->!row.targetFiles().getFirst().endsWith(".json"))
            .collect(Collectors.groupingBy(row->row.targetFiles().getFirst(),TreeMap::new,Collectors.toList()));
        for(final var script:scripts.entrySet()) {
            SafeFiles.checkCancelled();
            final var changes=script.getValue().stream().map(PlannedRecipe::change).toList();
            final var generated=adapter.generate(changes,context);
            final String legacy=resolver.defaultPath(context.profile(),changes.getFirst().id(),script.getValue().getFirst().format(),false);
            add(files,script.getKey(),generated.get(legacy));
        }
    }

    private void add(final Map<String,String> files,final String path,final String content) {
        if(content==null)throw new IllegalArgumentException("Exporter did not generate expected file for "+path);
        if(files.putIfAbsent(path,content)!=null)throw new IllegalArgumentException("Two artifacts target "+path);
    }

    void preservePackMetadata(final Path root,final Map<String,String> owned,final Map<String,String> files)throws IOException {
        final var reader=new dev.recipeeditor.registry.ResourceJsonReader();
        for(final var path:List.copyOf(files.keySet())) {
            if(!(path.equals("pack.mcmeta")||path.endsWith("/pack.mcmeta"))||owned.containsKey(path))continue;
            final var file=ExportPaths.inside(root,path);
            if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS))continue;
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid pack metadata file: "+path);
            try(final var stream=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
                final var current=reader.read(new String(SafeFiles.read(stream,64*1024),StandardCharsets.UTF_8));
                final var next=reader.read(files.get(path));
                if(!current.path("pack").path("pack_format").equals(next.path("pack").path("pack_format")))
                    throw new IOException("Existing pack.mcmeta has an incompatible pack_format: "+path);
                files.remove(path);
            }
        }
    }

    void verifyTree(final Set<String> paths)throws IOException {
        final var normalized=new HashSet<String>();
        for(final var path:paths)if(!normalized.add(path.toLowerCase(Locale.ROOT)))
            throw new IOException("File names collide on Windows: "+path);
        for(final var path:normalized)for(int offset=path.indexOf('/');offset>=0;offset=path.indexOf('/',offset+1))
            if(normalized.contains(path.substring(0,offset)))throw new IOException("Export file is also a parent directory: "+path);
    }

    private ExportDiagnostic error(final String path,final List<PlannedRecipe> rows,final String message) {
        return new ExportDiagnostic(ExportDiagnostic.Level.ERROR,ExportDiagnostic.Code.EXPORT_FILE_CONFLICT,
            path.isEmpty()?message:message+": "+path,rows.stream().map(row->row.change().id()).toList(),
            rows.getFirst().format(),"Choose compatible, distinct destinations",path);
    }
}
