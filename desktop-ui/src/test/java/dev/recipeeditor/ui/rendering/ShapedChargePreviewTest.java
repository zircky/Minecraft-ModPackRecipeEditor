package dev.recipeeditor.ui.rendering;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.ProjectRecipeAdapters;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static org.junit.jupiter.api.Assertions.*;

@Tag("external")
@EnabledIfSystemProperty(named="realModpack",matches=".+")
final class ShapedChargePreviewTest {
    @Test void rendersConfirmedSoulForgeVariantsFromTheInstalledAssets() throws Exception {
        final var root=Path.of(System.getProperty("realModpack"));
        final Path jar;
        try(final var files=Files.list(root.resolve("minecraft/mods"))){
            jar=files.filter(file->file.getFileName().toString().startsWith("blood-magic-")).findFirst().orElseThrow();
        }
        final var documents=new ArrayList<ResourceDocument>();
        final var textures=new ArrayList<ResourceSource>();
        final var adapters=new ProjectRecipeAdapters().registry();
        final var recipes=new ArrayList<RecipeDefinition>();
        read(jar,SourceType.MOD_JAR,documents,textures,true,recipes,adapters);
        for(final var archive:new VanillaAssetLocator().approvedArchives(root))
            read(archive,SourceType.VANILLA_ASSET,documents,textures,false,recipes,adapters);
        final var entries=recipes.stream().flatMap(recipe->recipe.outputs().stream()).filter(RecipeOutput.Fixed.class::isInstance)
                .map(output->((RecipeOutput.Fixed)output).id()).distinct().map(id->new RegistryEntry(id,ResourceKind.ITEM,id.toString(),"",Map.of(),
                        List.of(),List.of(),DiscoveryConfidence.CONFIRMED_BY_RUNTIME,"ISG")).toList();
        final var registry=new RegistryIndex(entries,new ResourceScanResult(documents,textures,List.of()));
        final var folder=Files.createDirectories(Path.of("build","phase26"));
        final var reader=new ResourceJsonReader();
        try(final var previews=new InventoryPreviewProvider()){
            int variants=0;
            for(final var recipe:recipes){
                final var output=(RecipeOutput.Fixed)recipe.outputs().getFirst();
                final var node=reader.read(output.rawDetails());
                if(!node.has("nbt"))continue;
                variants++;
                final var payload=node.path("nbt").asText();
                final var entry=registry.find(output.id()).getFirst();
                final var result=previews.preview(entry,registry,root,64,payload).get(10,TimeUnit.SECONDS);
                assertEquals("VERIFIED_EQUIVALENT_MODEL",result.source(),recipe.id()+": "+result.diagnostic());
                assertTrue(result.png().length>100);
                if(recipe.id().path().contains("silk_touch"))
                    Files.write(folder.resolve(recipe.id().path().replace('/','_')+".png"),result.png());
            }
            assertTrue(variants>=10);
            final var entry=registry.find(ResourceLocation.parse("bloodmagic:shaped_charge")).getFirst();
            assertEquals("PLACEHOLDER",previews.preview(entry,registry,root,64,"{Damage:1}").get(10,TimeUnit.SECONDS).source());
        }
    }
    private void read(final Path path,final SourceType type,final List<ResourceDocument> documents,
            final List<ResourceSource> textures,final boolean blood,final List<RecipeDefinition> recipes,
            final dev.recipeeditor.integrations.api.ModdedRecipeAdapterRegistry adapters)throws Exception{
        try(final var zip=new ZipFile(path.toFile())){
            for(final var entry:zip.stream().toList()){
                final String name=entry.getName();
                final var source=new ResourceSource(type,blood?List.of("bloodmagic"):List.of(),path,name,"installed ISG");
                if(name.contains("/textures/")&&name.endsWith(".png")&&(blood||name.endsWith("/iron_block.png")))
                    textures.add(source);
                else if(name.contains("/models/")&&name.endsWith(".json")&&
                        (blood&&name.contains("shaped_charge")||name.equals("assets/minecraft/models/block/block.json"))){
                    try(final var stream=zip.getInputStream(entry)){
                        documents.add(new ResourceDocument(source,new String(stream.readAllBytes(),StandardCharsets.UTF_8)));
                    }
                }else if(blood&&name.startsWith("data/bloodmagic/recipes/soulforge/")&&name.contains("shaped_charge")&&name.endsWith(".json")){
                    try(final var stream=zip.getInputStream(entry)){
                        final var id=ResourceLocation.parse("bloodmagic:"+name.substring("data/bloodmagic/recipes/".length(),name.length()-5));
                        recipes.add(adapters.parse(new RecipeParseContext(id,new RecipeTypeDefinition("bloodmagic:soulforge"),RecipeSource.from(source),
                                new String(stream.readAllBytes(),StandardCharsets.UTF_8))).recipe());
                    }
                }
            }
        }
    }
}
