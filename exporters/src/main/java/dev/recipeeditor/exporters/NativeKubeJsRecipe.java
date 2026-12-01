package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import java.util.*;

/** Emits only builder calls that can express the complete validated recipe. */
final class NativeKubeJsRecipe {
    private final ExportText text=new ExportText();

    String expression(final RecipeDefinition recipe,final boolean modern) {
        final var json=text.json(recipe.rawJson());
        try {
            final var used=new HashSet<>(Set.of("type","result","group"));
            final String type=json.path("type").asText();
            final var result=json.path("result");
            final String output=stack(result,type.equals("minecraft:stonecutting")?json.path("count").asInt(1):1,modern);
            final String call=switch(type) {
                case "minecraft:crafting_shaped" -> {
                    used.addAll(Set.of("pattern","key","category","show_notification"));
                    final var key=new StringJoiner(", ","{","}");
                    json.path("key").fields().forEachRemaining(entry->{
                        if(entry.getKey().equals("__proto__"))throw new IllegalArgumentException();
                        key.add(text.quote(entry.getKey())+": "+ingredient(entry.getValue()));
                    });
                    final var pattern=new StringJoiner(", ","[","]");
                    json.path("pattern").forEach(row->pattern.add(text.quote(row.asText())));
                    yield "shaped("+output+", "+pattern+", "+key+")";
                }
                case "minecraft:crafting_shapeless" -> {
                    used.addAll(Set.of("ingredients","category"));
                    yield "shapeless("+output+", "+ingredients(json.path("ingredients"))+")";
                }
                case "minecraft:stonecutting" -> {
                    used.addAll(Set.of("ingredient","count"));
                    yield "stonecutting("+output+", "+ingredient(json.path("ingredient"))+")";
                }
                case "minecraft:smithing_transform" -> {
                    used.addAll(Set.of("template","base","addition"));
                    yield "smithing("+output+", "+ingredient(json.path("template"))+", "+ingredient(json.path("base"))
                        +", "+ingredient(json.path("addition"))+")";
                }
                case "minecraft:smelting","minecraft:blasting","minecraft:smoking","minecraft:campfire_cooking" -> {
                    used.addAll(Set.of("ingredient","experience","cookingtime","category"));
                    final String method=type.endsWith("campfire_cooking")?"campfireCooking":type.substring("minecraft:".length());
                    final int defaultTime=type.endsWith("smelting")?200:type.endsWith("campfire_cooking")?600:100;
                    yield method+"("+output+", "+ingredient(json.path("ingredient"))+").xp("
                        +json.path("experience").asText("0")+").cookingTime("+json.path("cookingtime").asInt(defaultTime)+")";
                }
                default -> throw new IllegalArgumentException();
            };
            final var fields=json.fieldNames();
            while(fields.hasNext())if(!used.contains(fields.next()))throw new IllegalArgumentException();
            return "event."+call+property(json,"category")+property(json,"show_notification")
                +(json.has("group")?".group("+text.quote(json.path("group").asText())+")":"");
        } catch(IllegalArgumentException needsRawCodec) {
            return "event.custom(JSON.parse("+text.quote(recipe.rawJson())+"))";
        }
    }

    private String property(final JsonNode recipe,final String key) {
        final var value=recipe.get(key);
        return value==null?"":".set("+text.quote(key)+", "+value+")";
    }

    private String ingredient(final JsonNode value) {
        if(value.isArray())return ingredients(value);
        if(value.size()==1&&value.path("item").isTextual())return text.quote(value.path("item").asText());
        if(value.size()==1&&value.path("tag").isTextual())return text.quote("#"+value.path("tag").asText());
        throw new IllegalArgumentException();
    }

    private String ingredients(final JsonNode value) {
        final var result=new StringJoiner(", ","[","]");
        value.forEach(entry->result.add(ingredient(entry)));
        return result.toString();
    }

    private String stack(final JsonNode value,final int count,final boolean modern) {
        if(value.isTextual())return item(value.asText(),count);
        final String key=modern?"id":"item";
        final var id=value.path(key);
        if(!id.isTextual()||value.size()!=(value.has("count")?2:1))throw new IllegalArgumentException();
        return item(id.asText(),value.path("count").asInt(count));
    }

    private String item(final String id,final int count) {
        return count==1?text.quote(id):"Item.of("+text.quote(id)+", "+count+")";
    }
}
