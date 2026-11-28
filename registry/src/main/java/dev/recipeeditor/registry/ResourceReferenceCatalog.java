package dev.recipeeditor.registry;

import dev.recipeeditor.core.importing.InstalledMods;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

/** Recipe and tag operands are retained separately from selectable registry entries. */
public final class ResourceReferenceCatalog {
    public List<ResourceReference> collect(final TagIndex tags,final List<ResourceReference> recipeReferences){
        return Arrays.stream(ResourceKind.values()).flatMap(kind->collect(kind,tags,recipeReferences).stream()).toList();
    }

    List<ResourceReference> collect(final ResourceKind kind,final TagIndex tags,final List<ResourceReference> recipes){
        final var references=new LinkedHashSet<ResourceReference>();
        for(final var tag:tags.definitions())if(tag.kind()==kind)for(final var id:tag.values())
            references.add(new ResourceReference(kind,id,new ResourceSource(tag.source().type(),tag.source().modIds(),
                    tag.source().container(),tag.source().internalPath(),"Tag value reference; registration unknown")));
        recipes.stream().filter(reference->reference.kind()==kind).forEach(references::add);
        return List.copyOf(references);
    }

    public boolean missingMod(final ResourceReference reference,final RegistryIndex index,final InstalledMods installed){
        return !installed.contains(reference.id().namespace())&&index.find(reference.id()).stream()
                .noneMatch(entry->entry.kind()==reference.kind());
    }
}
