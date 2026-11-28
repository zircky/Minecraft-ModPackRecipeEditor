package dev.recipeeditor.ui;

import dev.recipeeditor.companionprotocol.ItemPreviewRequest;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeOutput;
import java.util.*;

final class RecipePreviewVariants {
    List<ItemPreviewRequest> collect(final List<RecipeDefinition> recipes){
        final var result=new LinkedHashSet<ItemPreviewRequest>();
        for(final var recipe:recipes){
            for(final var output:recipe.outputs()){
                if(output instanceof RecipeOutput.Fixed fixed)add(fixed.rawDetails(),result);
                if(output instanceof RecipeOutput.Capability capability&&capability.capability().equals("item"))add(capability.rawDetails(),result);
            }
            recipe.layout().machine().ifPresent(layout->layout.groups().forEach(group->group.slots().forEach(slot->add(slot.rawJson(),result))));
        }
        return List.copyOf(result);
    }
    private void add(final String raw,final Set<ItemPreviewRequest> result){
        if(!raw.contains("\"nbt"))return;
        add(RecipeSlotContent.parse(raw),result);
    }
    private void add(final RecipeSlotContent slot,final Set<ItemPreviewRequest> result){
        for(final var option:slot.alternatives())add(option,result);
        if(slot.kind()!=RecipeSlotContent.Kind.ITEM||slot.nbt().isEmpty())return;
        try{result.add(new ItemPreviewRequest(slot.id().toString(),64,"nbt",slot.nbt()));}
        catch(IllegalArgumentException unsupported){ /* The original payload remains in the recipe. */ }
    }
}
