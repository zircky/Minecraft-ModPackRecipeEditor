package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class RepeatedGeneratedScriptTest {
    @TempDir Path root;

    @Test void fiveRevisionsRetainUnselectedRecipesAndRejectExternalEdits() throws Exception {
        final var f=new ExportFixtures(root);
        final var compass=f.original("minecraft:compass",f.raw);
        final var clock=f.create("test:clock",f.raw);
        final var hopper=f.create("test:hopper",f.raw);
        final String file="kubejs/server_scripts/recipes/custom_recipes.js";
        for(int revision=1;revision<=5;revision++) {
            final var change=f.change(compass,RecipeChangeType.UPDATE,f.raw.replace("\"count\":2","\"count\":"+revision));
            try(var service=new RecipeExportService(f.planner)) {
                final var workspace=service.workspace(f.project).get(10,TimeUnit.SECONDS);
                final var context=f.context(List.of(change,clock,hopper),List.of(compass),ExportFormat.KUBEJS_JAVASCRIPT,
                    Map.of("kubejs","2001.6.5-build.26"),workspace.manifests(),OverwritePolicy.OWNED_UNCHANGED);
                final var selected=revision==1?context.savedChanges().changes().keySet():Set.of(compass.id());
                final var request=new ExportRequest(context,selected,Map.of(),List.of());
                final var plan=service.dryRun(request).get(10,TimeUnit.SECONDS);
                assertTrue(plan.valid(),plan.diagnostics().toString());
                assertEquals(Set.of(file),plan.files().keySet());
                assertEquals(revision==1?3:1,plan.recipes().size());
                assertEquals(ExportResult.Status.SUCCESS,service.export(plan,progress->{}).result().get(10,TimeUnit.SECONDS).status());
                final var script=Files.readString(f.target.resolve(file));
                assertEquals(1,script.split(java.util.regex.Pattern.quote(".id(\"minecraft:compass\")"),-1).length-1);
                assertTrue(script.contains(".id(\"test:clock\")")&&script.contains(".id(\"test:hopper\")"));
                final var result=service.workspace(f.project).get(10,TimeUnit.SECONDS).manifests();
                assertEquals(ExportManifest.revision(change),result.getFirst().revisions().get(file).get(compass.id().toString()));
                if(revision==5) {
                    Files.writeString(f.target.resolve(file),"// manual edit",StandardOpenOption.APPEND);
                    final var latest=f.context(List.of(change,clock,hopper),List.of(compass),ExportFormat.KUBEJS_JAVASCRIPT,
                        Map.of("kubejs","2001.6.5-build.26"),result,OverwritePolicy.OWNED_UNCHANGED);
                    final var blocked=f.planner.plan(new ExportRequest(latest,selected,Map.of(),List.of()));
                    assertFalse(blocked.valid());
                    assertTrue(blocked.diagnostics().stream().anyMatch(d->d.message().contains("modified outside")));
                    assertTrue(Files.readString(f.target.resolve(file)).endsWith("// manual edit"));
                    final var confirmed=f.context(List.of(change,clock,hopper),List.of(compass),ExportFormat.KUBEJS_JAVASCRIPT,
                        Map.of("kubejs","2001.6.5-build.26"),result,OverwritePolicy.BACKUP_AND_OVERWRITE);
                    final var replace=f.planner.plan(new ExportRequest(confirmed,selected,Map.of(),List.of()));
                    assertTrue(replace.valid(),replace.diagnostics().toString());
                    assertTrue(service.existingText(replace,file).get(10,TimeUnit.SECONDS).endsWith("// manual edit"));
                    assertEquals(ExportResult.Status.SUCCESS,service.export(replace,progress->{}).result().get(10,TimeUnit.SECONDS).status());
                    try(var backups=Files.walk(f.target.resolve(".recipe-editor-backups"))) {
                        final var contents=new ArrayList<String>();
                        for(final var backup:backups.filter(Files::isRegularFile).filter(path->path.endsWith(file)).toList())
                            contents.add(Files.readString(backup));
                        assertTrue(contents.stream().anyMatch(text->text.endsWith("// manual edit")));
                    }
                    assertFalse(Files.readString(f.target.resolve(file)).contains("// manual edit"));
                }
            }
        }
    }
}
