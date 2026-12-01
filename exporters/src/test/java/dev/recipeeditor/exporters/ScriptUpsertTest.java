package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class ScriptUpsertTest {
    @TempDir Path root;

    @Test void adoptsLegacyScriptPreservesUserCodeAndRejectsAStalePlan() throws Exception {
        final var f=new ExportFixtures(root);
        final var compass=f.original("minecraft:compass",f.raw);
        final var changed=f.change(compass,RecipeChangeType.UPDATE,f.raw);
        final var context=f.context(List.of(changed),List.of(compass),ExportFormat.KUBEJS_JAVASCRIPT,
            Map.of("kubejs","2001.6.5-build.26"),List.of(),OverwritePolicy.REFUSE);
        final String target="kubejs/server_scripts/recipes/custom_recipes.js";
        final var file=f.target.resolve(target);
        Files.createDirectories(file.getParent());
        final String untouched="    e.shapeless('minecraft:clock', ['minecraft:gold_ingot']).id('minecraft:clock'); // keep";
        final String before="// user comment\r\nconst greeting = `literal ${10}`;\r\n"+
            "function helper(value) { return value * 2; }\r\nServerEvents.recipes(e => {\r\n"+
            "    e.remove({id: 'minecraft:compass'});\r\n    e.shapeless('minecraft:compass', ['minecraft:stone']).id('minecraft:compass');\r\n"+
            untouched+"\r\n});\r\n";
        Files.writeString(file,before);
        try(var service=new RecipeExportService(f.planner)) {
            assertEquals(List.of("custom_recipes.js"),service.scriptFiles(f.target,"kubejs/server_scripts/recipes").get());
            assertFalse(f.planner.plan(f.request(context)).valid());
            final var request=new ExportRequest(context,Set.of(compass.id()),Map.of(),List.of(),
                ExportFormat.KUBEJS_JAVASCRIPT,ScriptWriteMode.UPSERT_RECIPE,true);
            final var plan=f.planner.plan(request);
            assertTrue(plan.valid(),plan.diagnostics().toString());
            assertEquals(before,Files.readString(file));
            final var body=plan.files().get(target);
            assertTrue(body.contains(untouched));
            assertTrue(body.startsWith(before.substring(0,before.indexOf("    e.remove"))));
            assertEquals(2,new ScriptRecipeIndex(body).operations.stream().filter(operation->!operation.removal()).count());
            assertEquals(1,new ScriptRecipeIndex(body).operations.stream().filter(ScriptRecipeIndex.Operation::removal).count());
            Files.writeString(file,"// concurrent comment",StandardOpenOption.APPEND);
            assertEquals(ExportResult.Status.FAILED,service.export(plan,progress->{}).result().get().status());
            assertTrue(Files.readString(file).endsWith("// concurrent comment"));
            final var current=f.planner.plan(request);
            assertTrue(current.valid(),current.diagnostics().toString());
            assertEquals(ExportResult.Status.SUCCESS,service.export(current,progress->{}).result().get().status());
            assertTrue(Files.readString(file).endsWith("// concurrent comment"));
            assertTrue(service.workspace(f.project).get().manifests().getFirst().partialScripts().contains(target));
        }
    }

    @Test void indexFindsExplicitNativeAndGregTechIdsAndFlagsDynamicCalls() {
        final var index=new ScriptRecipeIndex("""
            ServerEvents.recipes(e => {
              e.recipes.gtceu.autoclave('fixture:sample').merge(JSON.parse('{}'));
              items.forEach(item => e.shaped(item, ['A'], {A:item}).id(item.id));
            });
            """);
        assertEquals(ResourceLocation.parse("fixture:autoclave/sample"),index.operations.getFirst().id());
        assertFalse(index.problems.isEmpty());
    }
}
