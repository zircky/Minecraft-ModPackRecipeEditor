package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;
import java.util.*;

/** Read-only projection of GTCEu codec content. Uses observed slots, independent of machine capacity or export. */
final class GregTechRecipeVisualization {
    boolean supports(final RuntimeData.Recipe recipe) {
        return recipe.adapter().startsWith("gtceu-") || recipe.serializer().equals("gtceu:machine")
                || recipe.runtimeClass().equals("com.gregtechceu.gtceu.api.recipe.GTRecipe");
    }

    Optional<RecipeDefinition> project(final ResourceLocation id,final RuntimeData.Recipe observed,
            final JsonObject state,final RecipeSource source) {
        if(!supports(observed)||observed.type().equals("UNKNOWN"))return Optional.empty();
        final var payload=object(state.get("codecPayload")).orElse(state);
        final var captured=object(state.get("visualPayload")).orElseGet(JsonObject::new);
        final var inputs=new ArrayList<IngredientDefinition>();
        final var outputs=new ArrayList<RecipeOutput>();
        final var groups=new ArrayList<Group>();
        final var properties=new LinkedHashMap<String,String>();
        for(final String role:List.of("inputs","outputs","tickInputs","tickOutputs")) {
            final var merged=new LinkedHashMap<String,JsonElement>();
            object(payload.get(role)).ifPresent(roles->roles.entrySet().forEach(e->merged.put(e.getKey(),e.getValue())));
            object(captured.get(role)).ifPresent(roles->roles.entrySet().forEach(e->merged.put(e.getKey(),e.getValue())));
            for(final var cap:merged.entrySet()) {
                if(!cap.getValue().isJsonArray())continue;
                final String capability=cap.getKey().replaceFirst("^gtceu:","");
                final boolean input=role.equals("inputs")||role.equals("tickInputs");
                final boolean tick=role.startsWith("tick");
                final String direction=(tick?"Tick ":"")+(input?"inputs":"outputs");
                if(capability.equals("eu")) {
                    final var energy=new ArrayList<String>();
                    cap.getValue().getAsJsonArray().forEach(entry->object(entry).map(x->x.get("content")).ifPresent(value->energy.add(energy(value))));
                    if(!energy.isEmpty())properties.put(tick?(input?"Energy input (EU/t)":"Energy output (EU/t)"):"Energy "+direction,String.join(", ",energy));
                    continue;
                }
                if(!capability.equals("item")&&!capability.equals("fluid")) {
                    if(!cap.getValue().getAsJsonArray().isEmpty())properties.put(direction+" · "+cap.getKey(),cap.getValue().toString());
                    continue;
                }
                final var slots=new ArrayList<Slot>();
                final boolean fluid=capability.equals("fluid");
                int index=0;
                for(final var entry:cap.getValue().getAsJsonArray()) {
                    index++;
                    try {
                        final var content=object(entry).orElseThrow();
                        final var value=content.get("content");
                        final var json=slot(value,fluid,0);
                        final var typed=RecipeSlotContent.parse(json.toString());
                        if(typed.state()==RecipeSlotState.UNKNOWN||typed.state()==RecipeSlotState.INVALID){
                            properties.put(direction+" · "+capability+" #"+index,entry.toString());
                            continue;
                        }
                        final String label=capability+" "+direction+" #"+index;
                        slots.add(new Slot(fluid?SlotKind.FLUID:SlotKind.ITEM,label,json.toString()));
                        final var ingredient=ingredient(typed,fluid,0);
                        if(input)inputs.add(ingredient);
                        else if(typed.kind()==RecipeSlotContent.Kind.ITEM)
                            outputs.add(new RecipeOutput.Fixed(typed.id(),Math.toIntExact(typed.amount()),false,json.toString()));
                        else outputs.add(new RecipeOutput.Capability(capability,ingredient,entry.toString()));
                        chance(properties,label,content,input);
                    } catch(IllegalArgumentException|IllegalStateException|NoSuchElementException|ArithmeticException invalid) {
                        properties.put(direction+" · "+capability+" #"+index,entry.toString());
                    }
                }
                if(!slots.isEmpty())groups.add(new Group((fluid?"Fluid ":"Item ")+direction,
                        input?Direction.INPUT:Direction.OUTPUT,slots));
            }
        }
        property(properties,"Duration (ticks)","duration",payload,captured);
        property(properties,"Energy input (EU/t)","inputEUt",payload,captured);
        property(properties,"Energy output (EU/t)","outputEUt",payload,captured);
        for(final String key:List.of("recipeConditions","conditions","data","dataSnbt","researchData","inputChanceLogics","outputChanceLogics",
                "tickInputChanceLogics","tickOutputChanceLogics","kubejs:actions"))property(properties,key,key,payload,captured);
        if(groups.isEmpty()&&properties.isEmpty())return Optional.empty();
        final var layout=new RecipeMachineLayout(Style.BATCH,groups,properties,Optional.empty());
        final var fields=properties.entrySet().stream().map(entry->new RecipeProperty(entry.getKey(),entry.getValue())).toList();
        return Optional.of(new RecipeDefinition(id,new RecipeTypeDefinition(observed.type()),inputs,outputs,
                new RecipeLayout(List.of(),Map.of(),Optional.of(layout)),fields,source,state.toString(),RecipeParseStatus.PARTIALLY_PARSED,List.of()));
    }

    private JsonElement slot(final JsonElement value,final boolean fluid,final int depth) {
        if(value==null||depth>8)throw new IllegalArgumentException("Unrecognized slot structure");
        if(value.isJsonArray()) {
            final var alternatives=new JsonArray();
            value.getAsJsonArray().forEach(choice->alternatives.add(slot(choice,fluid,depth+1)));
            return alternatives.size()==1?alternatives.get(0):alternatives;
        }
        if(!value.isJsonObject())return reference(value,fluid);
        final var original=value.getAsJsonObject();
        if(original.has("ingredient")&&original.has("count")&&!fluid
                && original.has("type")&&original.get("type").getAsString().equals("gtceu:sized"))
            return quantity(slot(original.get("ingredient"),false,depth+1),"count",original);
        if(fluid&&original.has("value")&&original.has("amount")) {
            final var raw=original.get("value");
            if(!raw.isJsonArray())return quantity(reference(raw,true),"amount",original);
            final var alternatives=new JsonArray();
            raw.getAsJsonArray().forEach(choice->alternatives.add(quantity(reference(choice,true),"amount",original)));
            return alternatives.size()==1?alternatives.get(0):alternatives;
        }
        return reference(value,fluid);
    }

    private JsonObject reference(final JsonElement value,final boolean fluid) {
        final var result=new JsonObject();
        if(value.isJsonObject()) {
            final var object=value.getAsJsonObject();
            if(object.has("type"))throw new IllegalArgumentException("Specialized ingredient codec");
            for(final String key:List.of(fluid?"fluid":"item","tag","nbt","count","amount","components"))
                if(object.has(key))result.add(key,object.get(key));
        } else if(value.isJsonPrimitive()&&value.getAsJsonPrimitive().isString()) {
            final String id=value.getAsString();
            result.addProperty(id.startsWith("#")?"tag":fluid?"fluid":"item",id.startsWith("#")?id.substring(1):id);
        }
        return result;
    }

    private JsonElement quantity(final JsonElement value,final String key,final JsonObject wrapper) {
        final var amount=wrapper.get(key);
        if(!amount.isJsonPrimitive()||!amount.getAsJsonPrimitive().isNumber()||!amount.getAsString().matches("[1-9][0-9]*"))
            throw new IllegalArgumentException("Quantity is not fixed");
        if(value.isJsonArray())value.getAsJsonArray().forEach(choice->quantity(choice,key,wrapper));
        else {
            value.getAsJsonObject().add(key,amount);
            if(wrapper.has("nbt"))value.getAsJsonObject().add("nbt",wrapper.get("nbt"));
        }
        return value;
    }

    private IngredientDefinition ingredient(final RecipeSlotContent slot,final boolean fluid,final int depth) {
        if(depth>8)return new IngredientDefinition.Unknown(slot.toString());
        return switch(slot.kind()) {
            case ALTERNATIVES -> new IngredientDefinition.Alternatives(slot.alternatives().stream().map(choice->ingredient(choice,fluid,depth+1)).toList());
            case FLUID -> new IngredientDefinition.Fluid(slot.id(),false,slot.amount(),slot.toString());
            case ITEM, TAG -> {
                if(fluid)yield new IngredientDefinition.Fluid(slot.id(),true,slot.amount(),slot.toString());
                final var value=slot.kind()==RecipeSlotContent.Kind.TAG?new IngredientDefinition.Tag(slot.id()):new IngredientDefinition.Item(slot.id());
                yield slot.amount()==1?value:new IngredientDefinition.Sized(value,slot.amount(),slot.toString());
            }
            default -> new IngredientDefinition.Unknown(slot.toString());
        };
    }

    private Optional<JsonObject> object(final JsonElement value) {
        return value!=null&&value.isJsonObject()?Optional.of(value.getAsJsonObject()):Optional.empty();
    }

    private void chance(final Map<String,String> properties,final String label,final JsonObject content,final boolean input) {
        if(!content.has("chance"))return;
        final var chance=content.get("chance");
        if(chance.isJsonPrimitive()&&chance.getAsJsonPrimitive().isNumber()&&chance.getAsDouble()==0&&input) {
            properties.put(label,"Non-consumable");
        } else properties.put(label+" chance",chance+(content.has("maxChance")?" / "+content.get("maxChance"):""));
    }

    private String energy(final JsonElement content) {
        if(!content.isJsonObject())return content.toString();
        final var value=content.getAsJsonObject();
        if(!value.has("voltage"))return content.toString();
        try { return Long.toString(Math.multiplyExact(value.get("voltage").getAsLong(),value.has("amperage")?value.get("amperage").getAsLong():1)); }
        catch(RuntimeException invalid) { return content.toString(); }
    }

    private void property(final Map<String,String> fields,final String label,final String key,final JsonObject payload,final JsonObject captured) {
        final var value=captured.has(key)?captured.get(key):payload.get(key);
        if(value!=null&&!value.isJsonNull())fields.put(label,value.toString());
    }
}
