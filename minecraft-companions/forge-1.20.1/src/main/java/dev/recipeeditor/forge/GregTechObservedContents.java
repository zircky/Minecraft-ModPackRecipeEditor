package dev.recipeeditor.forge;

import com.google.gson.*;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import java.util.*;

/** Projects each live capability independently when the complete recipe cannot be serialized. */
final class GregTechObservedContents {
    private final Map<Object,Codec<Object>> codecs=new IdentityHashMap<>();

    JsonObject capture(final Object recipe,final Class<?> recipeClass,final DynamicOps<JsonElement> ops,
            final List<String> notes) {
        final var result=new JsonObject();
        number(recipe,recipeClass,"duration").ifPresent(value->result.addProperty("duration",value));
        energy(recipe,recipeClass,"getInputEUt").ifPresent(value->result.addProperty("inputEUt",value));
        energy(recipe,recipeClass,"getOutputEUt").ifPresent(value->result.addProperty("outputEUt",value));
        for(final String role:List.of("inputs","outputs","tickInputs","tickOutputs")) {
            try {
                final var capabilities=(Map<?,?>)recipeClass.getField(role).get(recipe);
                final var encoded=new JsonObject();
                for(final var entry:capabilities.entrySet()) {
                    final Object capability=entry.getKey();
                    final var values=(List<?>)entry.getValue();
                    if(values.isEmpty())continue;
                    try {
                        final var kind=capability.getClass().getField("id").get(capability).toString();
                        final var contents=codecs.computeIfAbsent(capability,key->codec(key,values.get(0).getClass()));
                        final var slots=new JsonArray();
                        for(final Object value:values) {
                            final var element=contents.encodeStart(ops,value).resultOrPartial(notes::add);
                            element.ifPresent(slots::add);
                        }
                        if(slots.size()!=0)encoded.add(kind,slots);
                    } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
                        notes.add("GTCEu "+role+" capability unavailable: "+capability.getClass().getName());
                    }
                }
                if(encoded.size()!=0)result.add(role,encoded);
            } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {
                notes.add("GTCEu "+role+" could not be read from this build");
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Codec<Object> codec(final Object capability,final Class<?> content) {
        try {
            final var api=Class.forName("com.gregtechceu.gtceu.api.capability.recipe.RecipeCapability");
            return (Codec<Object>)content.getMethod("codec",api).invoke(null,capability);
        } catch(ReflectiveOperationException failure) { throw new IllegalArgumentException("Capability codec unavailable",failure); }
    }

    private Optional<Number> number(final Object recipe,final Class<?> type,final String field) {
        try { return Optional.of((Number)type.getField(field).get(recipe)); }
        catch(ReflectiveOperationException|RuntimeException|LinkageError failure) { return Optional.empty(); }
    }

    private Optional<Number> energy(final Object recipe,final Class<?> type,final String method) {
        try {
            final var stack=type.getMethod(method).invoke(recipe);
            return stack==null?Optional.empty():Optional.of((Number)stack.getClass().getMethod("getTotalEU").invoke(stack));
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) { return Optional.empty(); }
    }
}
