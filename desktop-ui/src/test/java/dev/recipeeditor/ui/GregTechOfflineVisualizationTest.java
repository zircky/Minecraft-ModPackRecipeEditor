package dev.recipeeditor.ui;

import dev.recipeeditor.companionclient.RuntimeSnapshotService;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("external")
@EnabledIfSystemProperty(named="runtimeSnapshotFile",matches=".+")
final class GregTechOfflineVisualizationTest {
    @Test void readsRealLegacySnapshotWithoutMinecraft() throws Exception {
        final var snapshot=new RuntimeSnapshotService().load(Path.of(System.getProperty("runtimeSnapshotFile")));
        final var adapter=new GregTechRecipeVisualization();
        final var resolver=new RecipeLayoutResolver();
        final var types=new HashSet<String>();
        final var projected=new HashSet<String>();
        int resources=0;
        for(final var row:snapshot.recipes()) {
            if(!adapter.supports(row))continue;
            types.add(row.type());
            final var observed=adapter.project(ResourceLocation.parse(row.id()),row,row.properties(),
                    new RuntimeRecipeBase().source(Path.of(snapshot.environment().sourceInstance()),row.adapter(),row.type(),row.serializer()));
            if(observed.isEmpty())continue;
            final var recipe=observed.orElseThrow();
            if(!recipe.inputs().isEmpty()||!recipe.outputs().isEmpty()) {
                assertTrue(resolver.resolve(recipe).flatMap(RecipeLayoutModel::machine).isPresent(),row.id());
                projected.add(row.type());
                resources++;
            }
        }
        assertFalse(types.isEmpty());
        final var version=snapshot.mods().stream().filter(mod->mod.id().equals("gtceu")).findFirst().orElseThrow().version();
        if(version.equals("7.1.4"))assertFalse(projected.isEmpty());
        else if(snapshot.recipes().stream().filter(adapter::supports).allMatch(row->row.properties().size()==0))assertTrue(projected.isEmpty());
        System.out.println("GTCEu "+version+" · observed types "+types.size()+" · types with resource layouts "+projected.size()
                +" · recipes with resource layouts "+resources);
    }
}
