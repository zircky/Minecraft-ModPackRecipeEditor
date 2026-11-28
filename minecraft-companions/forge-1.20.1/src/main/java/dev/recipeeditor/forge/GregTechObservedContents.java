package dev.recipeeditor.forge;

import com.google.gson.*;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import java.lang.reflect.Method;
import java.util.*;

/** Reads GTCEu 8 public content records and registered serializers on the server thread. */
final class GregTechObservedContents {
    record Capture(JsonObject payload, JsonObject diagnostics, boolean complete) {}
    private final Class<?> recipeClass, capabilityClass, contentClass, serializerClass, conditionClass;
    private interface Accessor { Object get(Object instance) throws ReflectiveOperationException; }
    private final Accessor value, chance, maxChance;
    private final java.lang.reflect.Field capabilityId;
    private final Method toJson;
    private final Map<Object,Codec<Object>> codecs=new IdentityHashMap<>();

    GregTechObservedContents(final Class<?> recipeClass) throws ReflectiveOperationException {
        this.recipeClass=recipeClass;
        final String api="com.gregtechceu.gtceu.api.";
        capabilityClass=Class.forName(api+"capability.recipe.RecipeCapability");
        contentClass=Class.forName(api+"recipe.content.Content");
        serializerClass=Class.forName(api+"recipe.content.IContentSerializer");
        conditionClass=Class.forName(api+"recipe.RecipeCondition");
        value=accessor("content");
        chance=accessor("chance");
        maxChance=accessor("maxChance");
        capabilityId=capabilityId();
        toJson=serializerClass.getMethod("toJson",Object.class);
    }
    private Accessor accessor(final String name)throws ReflectiveOperationException {
        try { return contentClass.getMethod(name)::invoke; }
        catch(NoSuchMethodException legacy){return contentClass.getField(name)::get;}
    }
    private java.lang.reflect.Field capabilityId()throws NoSuchFieldException {
        try{return capabilityClass.getField("id");}
        catch(NoSuchFieldException legacy){return capabilityClass.getField("name");}
    }

    JsonObject measure(final Object recipe,final List<String> notes) {
        final var stats=new JsonObject();
        for(final String role:List.of("inputs","outputs","tickInputs","tickOutputs")) {
            final var counts=new JsonObject();
            boolean complete=true;
            try {
                final var group=(Map<?,?>)recipeClass.getField(role).get(recipe);
                for(final var entry:group.entrySet())counts.addProperty(capabilityId.get(entry.getKey()).toString(),
                        ((List<?>)entry.getValue()).size());
            } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
                error(notes,role,failure);
                complete=false;
            }
            stats.add(role,counts);
            stats.addProperty(role+"Status",complete?"COMPLETE":"PARTIAL");
        }
        return stats;
    }

    Capture capture(final Object recipe, final DynamicOps<JsonElement> ops, final List<String> notes) {
        final var result=new JsonObject();
        final var stats=new JsonObject();
        final boolean duration=property(result,"duration",recipe,"duration",notes);
        boolean complete=duration;
        for(final String role:List.of("inputs","outputs","tickInputs","tickOutputs")) {
            final var expected=new JsonObject();
            final var encoded=new JsonObject();
            boolean readable=true;
            try {
                final var capabilities=(Map<?,?>)recipeClass.getField(role).get(recipe);
                for(final var entry:capabilities.entrySet()) {
                    final var capability=entry.getKey();
                    final String id=capabilityId.get(capability).toString();
                    final var values=(List<?>)entry.getValue();
                    expected.addProperty(id,values.size());
                    final var slots=new JsonArray();
                    for(final Object content:values) {
                        final var slot=encodeSlot(capability,content,role,id,ops,notes);
                        if(slot.has("extractionError"))readable=false;
                        slots.add(slot);
                    }
                    if(!slots.isEmpty())encoded.add(id,slots);
                }
            } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
                readable=false;
                error(notes,role,failure);
            }
            stats.add(role,expected);
            stats.addProperty(role+"Status",readable?"COMPLETE":"PARTIAL");
            if(encoded.size()!=0)result.add(role,encoded);
            complete &= readable;
        }
        complete &= conditions(result,recipe,ops,notes);
        complete &= property(result,"data",recipe,"data",notes);
        complete &= chanceLogics(result,recipe,ops,notes);
        energy(recipe,"getInputEUt").filter(value->value.longValue()!=0).ifPresent(value->result.addProperty("inputEUt",value));
        energy(recipe,"getOutputEUt").filter(value->value.longValue()!=0).ifPresent(value->result.addProperty("outputEUt",value));
        return new Capture(result,stats,complete);
    }

    @SuppressWarnings("unchecked")
    private boolean chanceLogics(final JsonObject result,final Object recipe,final DynamicOps<JsonElement> ops,
            final List<String> notes) {
        boolean complete=true;
        try {
            final var registry=Class.forName("com.gregtechceu.gtceu.api.registry.GTRegistries").getField("CHANCE_LOGICS").get(null);
            final var codec=(Codec<Object>)registry.getClass().getMethod("codec").invoke(registry);
            for(final String field:List.of("inputChanceLogics","outputChanceLogics","tickInputChanceLogics","tickOutputChanceLogics")) {
                final var values=(Map<?,?>)recipeClass.getField(field).get(recipe);
                final var encoded=new JsonObject();
                for(final var entry:values.entrySet()) {
                    final String id=capabilityId.get(entry.getKey()).toString();
                    final var value=codec.encodeStart(ops,entry.getValue()).result();
                    if(value.isPresent())encoded.add(id,value.orElseThrow());
                    else {
                        error(notes,field+" "+id,new IllegalArgumentException("Unregistered chance logic"));
                        complete=false;
                    }
                }
                if(encoded.size()!=0)result.add(field,encoded);
            }
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
            error(notes,"chance logic",failure);
            return false;
        }
        return complete;
    }

    @SuppressWarnings("unchecked")
    private JsonObject encodeSlot(final Object capability,final Object content,final String role,final String id,
            final DynamicOps<JsonElement> ops,final List<String> notes) {
        final var slot=new JsonObject();
        try {
            final Object inner=value.get(content);
            slot.addProperty("contentClass",inner.getClass().getName());
            final var probability=(Number)chance.get(content);
            slot.addProperty("chance",probability);
            slot.addProperty("maxChance",(Number)maxChance.get(content));
            if(probability.intValue()==0 && (role.equals("inputs")||role.equals("tickInputs")))
                slot.addProperty("nonConsumableInput",true);
            final var serializer=capabilityClass.getField("serializer").get(capability);
            Optional<JsonElement> encoded;
            try {
                final var encoder=codecs.computeIfAbsent(capability,key->{
                    try { return (Codec<Object>)serializerClass.getMethod("codec").invoke(serializer); }
                    catch(ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
                });
                encoded=encoder.encodeStart(ops,inner).result();
            }
            catch(RuntimeException|LinkageError failure) { encoded=Optional.empty(); error(notes,role+" "+id+" codec",failure); }
            if(encoded.isPresent())slot.add("content",encoded.orElseThrow());
            else {
                final var json=(JsonElement)toJson.invoke(serializer,inner);
                if(json==null||json.isJsonNull())throw new IllegalStateException("Native serializer returned no content");
                slot.add("content",json);
                slot.addProperty("serialization","NATIVE_JSON");
            }
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
            slot.addProperty("extractionError",error(notes,role+" "+id+" "+content.getClass().getName(),failure));
        }
        return slot;
    }

    @SuppressWarnings("unchecked")
    private boolean conditions(final JsonObject result,final Object recipe,final DynamicOps<JsonElement> ops,
            final List<String> notes) {
        final var rows=new JsonArray();
        boolean complete=true;
        try {
            final var codec=(Codec<Object>)conditionClass.getField("CODEC").get(null);
            for(final var condition:(List<?>)recipeClass.getField("conditions").get(recipe)) {
                try {
                    if(condition.getClass().getName().equals("com.gregtechceu.gtceu.common.recipe.condition.ResearchCondition")) {
                        final var data=condition.getClass().getMethod("getData").invoke(condition);
                        if(data!=null)result.add("researchData",(JsonElement)data.getClass().getMethod("toJson").invoke(data));
                    }
                    final var encoded=codec.encodeStart(ops,condition).result();
                    if(encoded.isPresent())rows.add(encoded.orElseThrow());
                    else {
                        final var unknown=new JsonObject();
                        unknown.addProperty("runtimeClass",condition.getClass().getName());
                        unknown.addProperty("extractionError","Native condition codec could not encode");
                        rows.add(unknown);
                        error(notes,"condition "+condition.getClass().getName(),new IllegalArgumentException("Native condition codec could not encode"));
                        complete=false;
                    }
                } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
                    error(notes,"condition "+condition.getClass().getName(),failure);
                    complete=false;
                }
            }
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
            error(notes,"conditions",failure);
            return false;
        }
        if(!rows.isEmpty())result.add("recipeConditions",rows);
        return complete;
    }

    private boolean property(final JsonObject result,final String key,final Object recipe,final String field,
            final List<String> notes) {
        try {
            final var value=recipeClass.getField(field).get(recipe);
            if(value instanceof Number number)result.addProperty(key,number);
            else if(value instanceof net.minecraft.nbt.CompoundTag nbt&&!nbt.isEmpty()) {
                result.addProperty("dataSnbt",nbt.toString());
                if(nbt.contains("ebf_temp",net.minecraft.nbt.Tag.TAG_ANY_NUMERIC)){
                    final var properties=new JsonObject();properties.addProperty("ebf_temp",nbt.getInt("ebf_temp"));
                    result.add("data",properties);
                }
            }
            return true;
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
            error(notes,field,failure);
            return false;
        }
    }

    private Optional<Number> energy(final Object recipe,final String method) {
        try {
            final var stack=recipeClass.getMethod(method).invoke(recipe);
            return stack==null?Optional.empty():Optional.of((Number)stack.getClass().getMethod("getTotalEU").invoke(stack));
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) { return Optional.empty(); }
    }

    private String error(final List<String> notes,final String stage,final Throwable failure) {
        final var cause=failure instanceof java.lang.reflect.InvocationTargetException wrapped ? wrapped.getCause() : failure;
        final var detail=Objects.toString(cause.getMessage(),"");
        final String message=stage+": "+cause.getClass().getSimpleName()+(detail.isBlank()?"":" "+detail.substring(0,Math.min(detail.length(),256)));
        if(notes.size()<16&&!notes.contains(message))notes.add(message);
        return message;
    }
}
