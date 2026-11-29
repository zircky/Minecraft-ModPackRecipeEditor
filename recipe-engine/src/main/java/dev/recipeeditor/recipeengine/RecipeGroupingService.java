package dev.recipeeditor.recipeengine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import dev.recipeeditor.registry.ResourceJsonReader;
import java.io.IOException;
import java.util.*;

/** Catalogue projection only. An unresolved output always gets its own row. */
public final class RecipeGroupingService {
    public record OutputIdentity(String kind, String id, String variant) {}
    public record Key(String type, Set<OutputIdentity> outputs) {
        public Key { outputs=Set.copyOf(outputs); }
    }
    public record Group(Optional<Key> key, List<RecipeDefinition> recipes) {
        public Group { recipes=List.copyOf(recipes); }
        public RecipeDefinition first(){return recipes.getFirst();}
        public int size(){return recipes.size();}
    }
    private record Bucket(List<RecipeDefinition> input, Group group) {
        boolean matches(final List<RecipeDefinition> candidates) {
            if(input.size()!=candidates.size())return false;
            for(int i=0;i<input.size();i++)if(input.get(i)!=candidates.get(i))return false;
            return true;
        }
    }
    private final Set<String> productionFields=Set.of("count","amount","chance","baseChance","maxChance","chanceBoost",
            "tierChanceBoost","chanceModifier","chanceModifiers","outputChance","outputChanceLogic","chanceLogic",
            "probability","mainchance","millibuckets","outputRole","contentClass","serialization");
    private final ResourceJsonReader reader=new ResourceJsonReader();
    private final Map<RecipeDefinition,Optional<Key>> signatures=new IdentityHashMap<>();
    private final Map<RecipeDefinition,Group> individual=new IdentityHashMap<>();
    private Map<Key,Bucket> previous=Map.of();
    private final Comparator<RecipeDefinition> order=Comparator.comparing(RecipeDefinition::id)
            .thenComparing(recipe->recipe.source().archivePath().toString())
            .thenComparing(recipe->recipe.source().internalPath())
            .thenComparing(RecipeDefinition::rawJson);

    public synchronized List<Group> group(final List<RecipeDefinition> recipes,final boolean grouped) {
        if(!grouped)return recipes.stream().map(recipe->individual.computeIfAbsent(recipe,this::individual)).toList();
        final var buckets=new LinkedHashMap<Object,List<RecipeDefinition>>();
        for(final var recipe:recipes) {
            if(Thread.currentThread().isInterrupted())return List.of();
            final Object key=signatures.computeIfAbsent(recipe,this::key).<Object>map(value->value).orElseGet(Object::new);
            buckets.computeIfAbsent(key,ignored->new ArrayList<>()).add(recipe);
        }
        final var result=new ArrayList<Group>(buckets.size());
        final var current=new HashMap<Key,Bucket>();
        buckets.forEach((key,variants)->{
            if(key instanceof Key signature){
                final var existing=previous.get(signature);
                final Bucket bucket;
                if(existing!=null&&existing.matches(variants))bucket=existing;
                else{
                    final var input=List.copyOf(variants);
                    if(variants.size()>1)variants.sort(order);
                    bucket=new Bucket(input,new Group(Optional.of(signature),variants));
                }
                current.put(signature,bucket);
                result.add(bucket.group());
            }else result.add(individual.computeIfAbsent(variants.getFirst(),this::individual));
        });
        previous=current;
        return List.copyOf(result);
    }

    private Group individual(final RecipeDefinition recipe){return new Group(Optional.empty(),List.of(recipe));}

    public synchronized void forget(final RecipeDefinition recipe){signatures.remove(recipe);individual.remove(recipe);}

    public synchronized void clear(){signatures.clear();individual.clear();previous=Map.of();}

    public Group orderedGroup(final Key key,final List<RecipeDefinition> recipes){
        final var sorted=new ArrayList<>(recipes);
        if(sorted.size()>1)sorted.sort(order);
        return new Group(Optional.of(key),sorted);
    }

    public Optional<Key> key(final RecipeDefinition recipe) {
        if(recipe.type().location().isEmpty()||recipe.outputs().isEmpty()||recipe.status()==RecipeParseStatus.INVALID
                ||recipe.status()==RecipeParseStatus.UNSUPPORTED||recipe.diagnostics().stream()
                .anyMatch(note->note.message().toLowerCase(Locale.ROOT).contains("unresolved")&&note.message().toLowerCase(Locale.ROOT).contains("output")))
            return Optional.empty();
        final var outputs=new HashSet<OutputIdentity>();
        for(final var output:recipe.outputs()){
            final var signature=output(output);
            if(signature.isEmpty())return Optional.empty();
            outputs.add(signature.orElseThrow());
        }
        return Optional.of(new Key(recipe.type().displayId(),outputs));
    }

    private Optional<OutputIdentity> output(final RecipeOutput output) {
        if(output instanceof RecipeOutput.Brew brew)
            return Optional.of(new OutputIdentity("brew",brew.definition().id().toString(),"{}"));
        if(output instanceof RecipeOutput.Fixed fixed&&!fixed.copiesBaseData())
            return details("item",fixed.id().toString(),fixed.rawDetails());
        if(output instanceof RecipeOutput.Capability value) {
            final String kind=value.capability().replaceFirst("^gtceu:","");
            IngredientDefinition ingredient=value.ingredient();
            while(ingredient instanceof IngredientDefinition.Sized sized)ingredient=sized.ingredient();
            if(kind.equals("item")&&ingredient instanceof IngredientDefinition.Item item)
                return details(kind,item.id().toString(),value.rawDetails());
            if(kind.equals("fluid")&&ingredient instanceof IngredientDefinition.Fluid fluid&&!fluid.tag())
                return details(kind,fluid.id().toString(),value.rawDetails());
            if(Set.of("chemical","block").contains(kind)&&ingredient instanceof IngredientDefinition.Custom special) {
                try {
                    final var raw=reader.read(special.rawJson());
                    final var resource=raw==null?null:raw.get(kind);
                    if(resource!=null&&resource.isTextual())
                        return details(kind,dev.recipeeditor.core.ResourceLocation.parse(resource.asText()).toString(),value.rawDetails());
                }catch(IOException|IllegalArgumentException invalid){return Optional.empty();}
            }
        }
        return Optional.empty();
    }

    private Optional<OutputIdentity> details(final String kind,final String id,final String raw) {
        try {
            final var properties=JsonNodeFactory.instance.objectNode();
            if(raw!=null&&!raw.isBlank()) {
                final var node=reader.read(raw);
                if(node==null||!node.isObject()&&!node.isTextual())return Optional.empty();
                if(node.isTextual()&&!node.asText().equals(id))return Optional.empty();
                if(node.isObject()) {
                    final var stack=(ObjectNode)node;
                    final var content=stack.has(kind)||stack.has("id")?null:stack.get("content");
                    final var stackProperties=properties.objectNode();
                    copyStack(content==null?stack:content,kind,id,stackProperties);
                    if(!stackProperties.isEmpty())properties.set("stack",stackProperties);
                    if(content!=null) {
                        final var envelope=properties.putObject("envelope");
                        stack.fields().forEachRemaining(entry->{
                            if(!entry.getKey().equals("content")&&!productionFields.contains(entry.getKey()))
                                envelope.set(entry.getKey(),entry.getValue());
                        });
                        if(envelope.isEmpty())properties.remove("envelope");
                    }
                }
            }
            return Optional.of(new OutputIdentity(kind,id,canonical(properties).toString()));
        }catch(IOException|IllegalArgumentException invalid){return Optional.empty();}
    }

    private void copyStack(final JsonNode stack,final String kind,final String id,final ObjectNode properties) {
        if(!stack.isObject()){
            if(!stack.isTextual()||!stack.asText().equals(id))properties.set("stack",stack);
            return;
        }
        stack.fields().forEachRemaining(entry->{
            final String field=entry.getKey();
            if(productionFields.contains(field))return;
            if((field.equals(kind)||field.equals("id"))&&entry.getValue().isTextual()&&entry.getValue().asText().equals(id))return;
            if(field.equals("type")&&entry.getValue().asText().equals("gtceu:sized"))return;
            if((field.equals("ingredient")&&stack.path("type").asText().equals("gtceu:sized"))
                    || field.equals("value")&&kind.equals("fluid")) {
                final var value=entry.getValue();
                copyStack(value.isArray()&&value.size()==1?value.get(0):value,kind,id,properties);
            } else properties.set(field,entry.getValue());
        });
    }

    private JsonNode canonical(final JsonNode value) {
        if(value.isObject()){
            final var fields=new TreeMap<String,JsonNode>();
            value.fields().forEachRemaining(entry->fields.put(entry.getKey(),canonical(entry.getValue())));
            return JsonNodeFactory.instance.objectNode().setAll(fields);
        }
        if(value.isArray()){
            final var entries=JsonNodeFactory.instance.arrayNode();
            value.forEach(member->entries.add(canonical(member)));
            return entries;
        }
        return value;
    }
}
