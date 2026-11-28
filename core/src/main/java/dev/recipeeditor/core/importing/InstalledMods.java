package dev.recipeeditor.core.importing;

import java.util.*;

/** Project-local filter labels derived from the same imported definitions shown in Mods. */
public final class InstalledMods {
    private final Map<String,String> labels;

    public InstalledMods(final List<ModDefinition> definitions) {
        final var names=new TreeMap<String,String>();
        for(final var mod:definitions) {
            final var metadata=mod.metadata();
            names.putIfAbsent(metadata.id(),metadata.displayName().isBlank()?metadata.id():metadata.displayName());
        }
        names.put("minecraft","Minecraft");
        labels=Collections.unmodifiableMap(names);
    }

    public Set<String> ids(){return labels.keySet();}
    public List<String> filterIds(){
        final var ids=new ArrayList<String>(labels.size());
        ids.add("minecraft");
        labels.keySet().stream().filter(id->!id.equals("minecraft")).forEach(ids::add);
        return List.copyOf(ids);
    }
    public String label(final String id){return labels.getOrDefault(id,id);}
    public boolean contains(final String id){return labels.containsKey(id);}
}
