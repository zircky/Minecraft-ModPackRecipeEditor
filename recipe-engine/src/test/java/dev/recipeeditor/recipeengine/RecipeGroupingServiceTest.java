package dev.recipeeditor.recipeengine;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.SourceType;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RecipeGroupingServiceTest {
    private final RecipeGroupingService grouping=new RecipeGroupingService();

    @Test void separatesMachineAndStackIdentityAndOrdersByRecipeId() {
        final var a=recipe("test:a","test:autoclave",item("chip",1,""));
        final var b=recipe("test:b","test:autoclave",item("chip",2,"{\"item\":\"test:chip\",\"count\":2}"));
        final var otherMachine=recipe("test:c","test:assembler",item("chip",1,""));
        final var otherItem=recipe("test:d","test:autoclave",item("same_name",1,""));
        final var variants=grouping.group(List.of(b,otherMachine,otherItem,a),true);
        assertEquals(3,variants.size());
        assertEquals(List.of(a,b),variants.getFirst().recipes());
        assertEquals(4,grouping.group(List.of(b,otherMachine,otherItem,a),false).size());
        assertEquals(1,grouping.group(List.of(b),true).getFirst().size());
    }

    @Test void distinguishesSecondaryOutputsComponentsChancesAndDynamicResults() {
        final var cobre=item("copper",1,"");
        final var gold=item("gold",1,"");
        final var iron=item("iron",1,"");
        final var a=recipe("test:a","test:mixer",cobre,gold);
        final var reordered=recipe("test:b","test:mixer",gold,cobre);
        final var b=recipe("test:c","test:mixer",cobre,iron);
        final var nbt=recipe("test:d","test:mixer",item("copper",1,"{\"nbt\":{\"configuration\":1}}"),gold);
        final var component=recipe("test:e","test:mixer",item("copper",1,"{\"components\":{\"test:configuration\":1}}"),gold);
        final var chance=recipe("test:f","test:mixer",item("copper",1,"{\"chance\":50,\"maxChance\":100}"),gold);
        final var dynamic=recipe("test:g","test:mixer",new RecipeOutput.Dynamic("changes with input"));
        final var moreDynamic=recipe("test:h","test:mixer",new RecipeOutput.Dynamic("changes with input"));
        assertEquals(7,grouping.group(List.of(a,reordered,b,nbt,component,chance,dynamic,moreDynamic),true).size());
    }

    private RecipeDefinition recipe(final String id,final String type,final RecipeOutput... results) {
        return new RecipeDefinition(ResourceLocation.parse(id),new RecipeTypeDefinition(type),List.of(),List.of(results),
                new RecipeLayout(),List.of(),new RecipeSource(SourceType.MOD_JAR,List.of("test"),Path.of("test.jar"),id,"fixture"),
                "{}",RecipeParseStatus.PARSED,List.of());
    }

    private RecipeOutput item(final String id,final int amount,final String details) {
        return new RecipeOutput.Fixed(ResourceLocation.parse("test:"+id),amount,false,details);
    }
}
