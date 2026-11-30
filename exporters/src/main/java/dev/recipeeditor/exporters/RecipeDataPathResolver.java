package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.MinecraftCompatibilityRegistry;

/** New Minecraft layouts require an explicit version entry, not a guessed plural directory. */
public final class RecipeDataPathResolver {
    private final MinecraftCompatibilityRegistry compatibility=new MinecraftCompatibilityRegistry();
    public String resolve(final String minecraftVersion,final ResourceLocation id){
        final var adapter=compatibility.find(minecraftVersion).filter(format->format.datapackFormat()>0)
            .orElseThrow(()->new IllegalArgumentException("Unsupported recipe data layout: "+minecraftVersion));
        return ExportPaths.relative(adapter.layout().recipePath(id));
    }
}
