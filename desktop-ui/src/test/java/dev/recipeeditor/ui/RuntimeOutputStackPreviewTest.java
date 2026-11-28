package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionprotocol.*;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.ProjectRecipeParsers;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RuntimeOutputStackPreviewTest {
    @Test void observedSoulForgeStacksReachPreviewCollectionWithDistinctPayloads(){
        final var recipes=new ArrayList<RuntimeData.Recipe>();
        for(int level:List.of(1,2)){
            final var state=new JsonObject();
            state.add("observedOutputStack",ProtocolCodec.GSON.toJsonTree(new ItemStackDescriptor("bloodmagic:shaped_charge",6,
                    ItemStackDescriptor.PayloadFormat.SNBT,"{Damage:"+level+"}","1.20.1")));
            recipes.add(new RuntimeData.Recipe("bloodmagic:test_"+level,"bloodmagic:soulforge","bloodmagic:soulforge",
                    "wayoftime.bloodmagic.recipe.RecipeTartaricForge","generic",RuntimeData.Support.PARTIALLY_SUPPORTED,state,"fixture",List.of()));
        }
        final var snapshot=new RuntimeData.Snapshot(2,"test",true,new RuntimeData.Environment("test",Path.of(".").toAbsolutePath().toString(),
                "1.20.1","FORGE","47","0.1",0,"now"),List.of(),List.of(),recipes,List.of(),List.of());
        final var tags=new TagIndex(List.of());
        final var originals=new RecipeIndex(List.of(),tags);
        final var registry=new RegistryIndex(List.of());
        final var catalog=new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals,snapshot),snapshot,tags,
                new RecipeValidator(new ProjectRecipeParsers().parsers(),registry),
                new IntegrationContext("1.20.1",ModLoaderType.FORGE,Map.of(),Map.of()));
        final var requests=new RecipePreviewVariants().collect(catalog.visible().recipes());
        assertEquals(Set.of("{Damage:1}","{Damage:2}"),new HashSet<>(requests.stream().map(ItemPreviewRequest::nbt).toList()));
        assertTrue(catalog.authorable().recipes().isEmpty());
    }

    @Test void explicitIngredientsAndReadOnlyRecipesShareTheVariantQueue(){
        final var source=new dev.recipeeditor.recipeengine.RecipeSource(SourceType.MOD_JAR,List.of(),Path.of("fixture.jar"),"test.json","fixture");
        final var ingredient=new dev.recipeeditor.recipeengine.IngredientDefinition.Custom("forge:nbt","""
                {"type":"forge:nbt","item":"test:component","nbt":"{Damage:4}"}
                """);
        final var recipe=new dev.recipeeditor.recipeengine.RecipeDefinition(dev.recipeeditor.core.ResourceLocation.parse("test:recipe"),
                new dev.recipeeditor.recipeengine.RecipeTypeDefinition("test:fixture"),List.of(ingredient),List.of(),
                new dev.recipeeditor.recipeengine.RecipeLayout(List.of(),Map.of("x",ingredient)),List.of(),source,
                "{}",dev.recipeeditor.recipeengine.RecipeParseStatus.PARTIALLY_PARSED,List.of());
        final var requests=new RecipePreviewVariants().collect(List.of(),List.of(recipe));
        assertEquals(List.of(new ItemPreviewRequest("test:component",64,"nbt","{Damage:4}")),requests);
    }
}
