package dev.recipeeditor.exporters;

import java.util.List;
import java.nio.file.Path;
import java.util.Set;
import java.util.HashSet;
public record ExportWorkspace(List<ExportProfile> profiles,List<ExportManifest> manifests,String selectedProfileId) {
    public ExportWorkspace { profiles=List.copyOf(profiles);manifests=List.copyOf(manifests); }
    public ExportWorkspace(final List<ExportProfile> profiles,final List<ExportManifest> manifests){this(profiles,manifests,"");}
    public ExportWorkspace() {this(List.of(),List.of(),"");}

    public Set<Path> verifiedJsonSources(final Path game) {
        final var result=new HashSet<Path>();
        for(final var manifest:manifests)for(final var entry:manifest.fileHashes().entrySet()) {
            if(!entry.getKey().endsWith(".json"))continue;
            try {
                final var root=manifest.targetDirectory().toAbsolutePath().normalize();
                final var candidate=root.resolve(entry.getKey()).normalize();
                if(!candidate.startsWith(game.toAbsolutePath().normalize()))continue;
                final var file=ExportPaths.inside(root,entry.getKey());
                if(java.nio.file.Files.isRegularFile(file)&&file.toRealPath().equals(file)&&ExportPaths.hash(file).equals(entry.getValue()))
                    result.add(file);
            }catch(java.io.IOException|IllegalArgumentException unavailable) {
                // An unverified file remains an ordinary competing source.
            }
        }
        return Set.copyOf(result);
    }

    public boolean recognizesExportedUpdate(final String recipeId,final String raw) {
        final String revision=ExportManifest.revision("UPDATE",raw);
        return manifests.stream().flatMap(manifest->manifest.revisions().values().stream())
            .anyMatch(members->revision.equals(members.get(recipeId)));
    }
}
