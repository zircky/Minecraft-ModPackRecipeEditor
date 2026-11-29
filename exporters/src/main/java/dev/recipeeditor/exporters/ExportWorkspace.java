package dev.recipeeditor.exporters;

import java.util.List;
public record ExportWorkspace(List<ExportProfile> profiles,List<ExportManifest> manifests,String selectedProfileId) {
    public ExportWorkspace { profiles=List.copyOf(profiles);manifests=List.copyOf(manifests); }
    public ExportWorkspace(final List<ExportProfile> profiles,final List<ExportManifest> manifests){this(profiles,manifests,"");}
    public ExportWorkspace() {this(List.of(),List.of(),"");}
}
