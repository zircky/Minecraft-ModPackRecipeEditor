package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

final class SmartExportTest {
    @TempDir Path root;

    @Test void stagesNewScriptDirectoriesAndAggregatesTwoRecipesOffline() throws Exception {
        final var f=new ExportFixtures(root);
        final var a=f.create("test:first",f.raw);
        final var b=f.create("test:second",f.raw);
        final String folder="kubejs/server_scripts/gregtech/hv";
        final String relative=folder+"/my_recipes.js";
        final var settings=settings(new ExportTarget(folder,"my_recipes.js"),new ExportTarget(),Map.of());
        final var context=configure(f.context(List.of(a,b),ExportFormat.KUBEJS),settings,OverwritePolicy.REFUSE);
        try(final var service=new RecipeExportService(f.planner)) {
            final var before=service.dryRun(f.request(context)).get(10,TimeUnit.SECONDS);
            assertTrue(before.valid(),before.diagnostics().toString());
            assertEquals(Set.of(relative),before.files().keySet());
            assertEquals(1,before.newFileCount());
            assertFalse(Files.exists(f.target.resolve(folder)));
            final String script=before.files().get(relative);
            assertEquals(1,script.split("ServerEvents\\.recipes",-1).length-1);
            assertTrue(script.contains("test:first"));
            assertTrue(script.contains("test:second"));
            assertEquals(ExportResult.Status.SUCCESS,service.export(before,p->{}).result().get(10,TimeUnit.SECONDS).status());
            assertEquals(script,Files.readString(f.target.resolve(relative)));
            assertEquals(settings,service.workspace(f.project).get(10,TimeUnit.SECONDS).profiles().getFirst().targets());
        }
    }

    @Test void refusesUserScriptDuringPreviewAndIfItAppearsBeforeApply() throws Exception {
        final var f=new ExportFixtures(root);
        final var recipe=f.create("test:first",f.raw);
        final String relative="kubejs/server_scripts/recipes/custom.js";
        final var context=configure(f.context(List.of(recipe),ExportFormat.KUBEJS),
            settings(new ExportTarget("","custom"),new ExportTarget(),Map.of()),OverwritePolicy.REFUSE);
        final var request=f.request(context);
        final var preview=f.planner.plan(request);
        assertTrue(preview.valid());
        final var file=f.target.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file,"// user");
        assertEquals(ExportTargetResolver.State.FILE_EXISTS,new ExportTargetResolver().inspect(context.profile(),recipe,ExportFormat.KUBEJS,false).state());
        assertFalse(f.planner.plan(request).valid());
        assertThrows(IOException.class,()->new ExportFileWriter().write(preview,new ExportControl(),p->{},()->{}));
        assertEquals("// user",Files.readString(file));
    }

    @Test void defaultAndOverrideProduceMixedPlanWithValidDatapackMetadata() throws Exception {
        final var f=new ExportFixtures(root);
        final var a=f.create("test:one",f.raw);
        final var b=f.create("test:tools/two",f.raw);
        final var override=new ExportTargetOverride(ExportFormat.KUBEJS,new ExportTarget("kubejs/server_scripts/custom","{namespace}_{recipe_path}"));
        final var context=configure(f.context(List.of(a,b),ExportFormat.DATAPACK),
            settings(new ExportTarget(),new ExportTarget("datapacks/chosen",""),Map.of(a.id(),override)),OverwritePolicy.REFUSE);
        final var plan=f.planner.plan(new ExportRequest(context,context.savedChanges().changes().keySet(),Map.of(),List.of(),ExportFormat.AUTO));
        assertTrue(plan.valid(),plan.diagnostics().toString());
        assertEquals(Set.of("kubejs/server_scripts/custom/test_one.js","datapacks/chosen/pack.mcmeta",
            "datapacks/chosen/data/test/recipes/tools/two.json"),plan.files().keySet());
        assertTrue(plan.files().get("datapacks/chosen/pack.mcmeta").contains("\"pack_format\":15"));
        final Path existing=f.target.resolve("datapacks/chosen/pack.mcmeta");
        final String metadata="{\"pack\":{\"pack_format\":15,\"description\":\"Existing pack\"}}";
        Files.createDirectories(existing.getParent());
        Files.writeString(existing,metadata);
        final var next=f.planner.plan(new ExportRequest(context,context.savedChanges().changes().keySet(),Map.of(),List.of(),ExportFormat.AUTO));
        assertTrue(next.valid(),next.diagnostics().toString());
        assertFalse(next.files().containsKey("datapacks/chosen/pack.mcmeta"));
        new ExportFileWriter().write(next,new ExportControl(),p->{},()->{});
        assertEquals(metadata,Files.readString(existing));
    }

    @Test void rejectsDuplicateJsonTargetAndExplainsTheRecipeIdentityChange() throws Exception {
        final var f=new ExportFixtures(root);
        final var a=f.create("test:first",f.raw);
        final var b=f.create("test:second",f.raw);
        final var setting=new ExportTargetOverride(ExportFormat.DATAPACK,new ExportTarget("datapacks/chosen/data/test/recipes","first"));
        final var context=configure(f.context(List.of(a,b),ExportFormat.DATAPACK),
            settings(new ExportTarget(),new ExportTarget(),Map.of(a.id(),setting,b.id(),setting)),OverwritePolicy.REFUSE);
        final var plan=f.planner.plan(new ExportRequest(context,context.savedChanges().changes().keySet(),Map.of(),List.of(),ExportFormat.AUTO));
        assertFalse(plan.valid());
        assertTrue(plan.diagnostics().stream().anyMatch(d->d.message().contains("test:second would become test:first")));
    }

    @Test void datapackFolderNamedDataRemainsAPackRoot() throws Exception {
        final var f=new ExportFixtures(root);
        final var recipe=f.create("test:nested/recipe",f.raw);
        final var context=configure(f.context(List.of(recipe),ExportFormat.DATAPACK),
            settings(new ExportTarget(),new ExportTarget("datapacks/data",""),Map.of()),OverwritePolicy.REFUSE);
        final var plan=f.planner.plan(f.request(context));
        assertTrue(plan.valid(),plan.diagnostics().toString());
        assertEquals(Set.of("datapacks/data/pack.mcmeta","datapacks/data/data/test/recipes/nested/recipe.json"),plan.files().keySet());
    }

    @ParameterizedTest
    @ValueSource(strings={"my:recipes","CON","com¹","recipe?","recipe.","recipe ","a/b","a\\b","my\"recipes"})
    void rejectsInvalidWindowsNames(final String name) throws Exception {
        final var f=new ExportFixtures(root);
        final var recipe=f.create("test:one",f.raw);
        final var profile=configure(f.context(List.of(recipe),ExportFormat.KUBEJS),
            settings(new ExportTarget("",name),new ExportTarget(),Map.of()),OverwritePolicy.REFUSE).profile();
        assertEquals(ExportTargetResolver.State.INVALID_FILENAME,
            new ExportTargetResolver().inspect(profile,recipe,ExportFormat.KUBEJS,false).state());
    }

    @ParameterizedTest
    @ValueSource(strings={"../../outside","C:\\outside","\\\\server\\share","/absolute"})
    void blocksAbsoluteAndTraversalTargetFolders(final String folder) throws Exception {
        final var f=new ExportFixtures(root);
        final var recipe=f.create("test:one",f.raw);
        final var profile=configure(f.context(List.of(recipe),ExportFormat.KUBEJS),
            settings(new ExportTarget(folder,"script"),new ExportTarget(),Map.of()),OverwritePolicy.REFUSE).profile();
        assertEquals(ExportTargetResolver.State.OUTSIDE_ROOT,
            new ExportTargetResolver().inspect(profile,recipe,ExportFormat.KUBEJS,false).state());
    }

    @Test void rejectsJunctionToOutsideRootOnWindows() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        final var f=new ExportFixtures(root);
        final var outside=Files.createDirectory(root.resolve("outside"));
        final var junction=Files.createDirectories(f.target.resolve("kubejs/server_scripts")).resolve("linked");
        final var process=new ProcessBuilder("cmd.exe","/d","/c","mklink","/J",junction.toString(),outside.toString())
            .redirectErrorStream(true).start();
        Assumptions.assumeTrue(process.waitFor(10,TimeUnit.SECONDS)&&process.exitValue()==0,"Junction creation unavailable");
        try {
            final var recipe=f.create("test:one",f.raw);
            final var context=configure(f.context(List.of(recipe),ExportFormat.KUBEJS),
                settings(new ExportTarget("kubejs/server_scripts/linked","script"),new ExportTarget(),Map.of()),OverwritePolicy.REFUSE);
            assertEquals(ExportTargetResolver.State.OUTSIDE_ROOT,
                new ExportTargetResolver().inspect(context.profile(),recipe,ExportFormat.KUBEJS,false).state());
            assertFalse(f.planner.plan(f.request(context)).valid());
            assertFalse(Files.exists(outside.resolve("script.js")));
        } finally {Files.deleteIfExists(junction);}
    }

    @Test void savedProfilesAreProjectScopedAndDeletionPreservesOwnershipAndFiles() throws Exception {
        final var f=new ExportFixtures(root);
        final var settings=settings(new ExportTarget("kubejs/server_scripts/new","{mod_id}_{recipe_type}"),
            new ExportTarget(),Map.of(ResourceLocation.parse("test:first"),new ExportTargetOverride(ExportFormat.DATAPACK,new ExportTarget("custom_pack",""))));
        final var profile=configure(f.context(List.of(f.create("test:one",f.raw)),ExportFormat.KUBEJS),settings,OverwritePolicy.REFUSE).profile();
        final var store=new ExportMetadataStore();
        final var other=root.resolve("other.json");
        final var legacy=f.plan(List.of(f.create("test:old",f.raw)),ExportFormat.DATAPACK);
        new ExportFileWriter().write(legacy,new ExportControl(),p->{},()->{});
        store.commit(f.project,profile,f.manifest(legacy));
        assertEquals(profile,new ExportMetadataStore().load(f.project).profiles().getFirst());
        assertEquals(profile.id(),store.load(f.project).selectedProfileId());
        assertTrue(store.load(other).profiles().isEmpty());
        store.deleteProfile(f.project,profile.id());
        final var loaded=store.load(f.project);
        assertTrue(loaded.profiles().isEmpty());
        assertEquals(1,loaded.manifests().size());
        for(final var path:legacy.files().keySet())assertTrue(Files.exists(f.target.resolve(path)));
    }

    private ExportTargetSettings settings(final ExportTarget script,final ExportTarget datapack,
            final Map<ResourceLocation,ExportTargetOverride> overrides) {
        return new ExportTargetSettings(script,new ExportTarget(),datapack,new ExportTarget(),"",overrides);
    }

    private ExportContext configure(final ExportContext context,final ExportTargetSettings settings,final OverwritePolicy policy) {
        final var old=context.profile();
        final var profile=new ExportProfile(old.id(),old.name(),old.targetDirectory(),old.preferredFormat(),
            policy,true,old.minecraftVersion(),old.loader(),old.kubeJsMode(),settings);
        return new ExportContext(context.modpack(),context.originals(),context.savedChanges(),context.projectFile(),profile,
            context.previousManifests(),context.blockedIds(),context.allowSourceDirectory(),context.gregTechSchemas());
    }
}
