package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.MinecraftCompatibilityRegistry;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.registry.SourceType;

/** New Minecraft layouts require an explicit version entry, not a guessed plural directory. */
public final class RecipeDataPathResolver {
    private final MinecraftCompatibilityRegistry compatibility=new MinecraftCompatibilityRegistry();
    public String resolve(final String minecraftVersion,final ResourceLocation id){
        final var adapter=compatibility.find(minecraftVersion).filter(format->format.datapackFormat()>0)
            .orElseThrow(()->new IllegalArgumentException("Unsupported recipe data layout: "+minecraftVersion));
        return ExportPaths.relative(adapter.layout().recipePath(id));
    }

    String kubeJsPath(final String version,final RecipeChange change) {
        final String expected=resolve(version,change.id());
        for(final var reference:change.originals()) {
            final var source=reference.source();
            if(source.type()==SourceType.RUNTIME)continue;
            final String entry=source.internalPath();
            if(!entry.equals(expected))
                throw new IllegalArgumentException("Original recipe entry "+entry+" does not match "+change.id()+" and the Minecraft "+version+" data layout (expected "+expected+")");
            org.slf4j.LoggerFactory.getLogger(RecipeDataPathResolver.class).debug(
                "Original recipe resource path preserved: recipe={}, archive={}, entry={}",change.id(),source.archivePath(),entry);
        }
        return "kubejs/"+expected;
    }
}
