package dev.recipeeditor.exporters;

import java.util.*;
public record ExportPlan(ExportRequest request,List<PlannedRecipe> recipes,Map<String,String> files,Map<String,String> expectedHashes,Set<String> obsoleteFiles,List<ExportDiagnostic> diagnostics) {
    public ExportPlan {recipes=List.copyOf(recipes);files=Collections.unmodifiableMap(new TreeMap<>(files));expectedHashes=Map.copyOf(expectedHashes);obsoleteFiles=Set.copyOf(obsoleteFiles);diagnostics=List.copyOf(diagnostics);}
    public boolean empty() {return request.selectedIds().isEmpty() && request.unchangedCopies().isEmpty();}
    public boolean valid() {return previewable() && diagnostics.stream().noneMatch(d->d.level()==ExportDiagnostic.Level.ERROR);}
    public boolean previewable() {return !empty() && diagnostics.stream().noneMatch(d->d.level()==ExportDiagnostic.Level.ERROR
        &&(d.code()!=ExportDiagnostic.Code.SOURCE_DIRECTORY_CONSENT_REQUIRED||request.context().stagingKubeJs()))
        &&recipes.stream().allMatch(r->r.capability().supported()&&r.resolvedFormat().isPresent()&&!r.targetFiles().isEmpty());}
    public long newFileCount() {return files.keySet().stream().filter(path->"".equals(expectedHashes.get(path))).count();}
    public long unchangedFileCount() {return files.entrySet().stream().filter(e->ExportText.hash(e.getValue()).equals(expectedHashes.get(e.getKey()))).count();}
    public long updatedFileCount() {return files.keySet().stream().filter(path->!expectedHashes.getOrDefault(path,"").isEmpty()).count()-unchangedFileCount();}
}
