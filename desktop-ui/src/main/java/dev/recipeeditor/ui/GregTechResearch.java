package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.editor.EffectiveRecipeIndex;
import dev.recipeeditor.core.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Resolves research by its recorded output, independently of the recipe's resource ID. */
final class GregTechResearch {
  record Key(String id, String type) {}

  record Link(RecipeDefinition recipe, Key key, boolean modern, ObjectNode payload,
              JsonNode carrier, JsonNode subject, JsonNode result) {
    boolean station() { return recipe.type().displayId().equals("gtceu:research_station"); }
    String capability(final String name) { return modern ? "gtceu:" + name : name; }

    JsonNode reference() {
      final var factory = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance;
      final var condition = factory.objectNode().put("type", modern ? "gtceu:research" : "research");
      final var entry = condition.putArray("research").addObject();
      entry.put(modern ? "research_id" : "researchId", key.id());
      final var stack = entry.putObject(modern ? "data_item" : "dataItem");
      stack.put("id", item(result)).put(modern ? "count" : "Count", payload.path("outputs")
          .path(capability("item")).path(0).path("content").path("count").asInt(1));
      if (modern) stack.set("components", result.path("components").deepCopy());
      else {
        // The exact legacy output SNBT is retained by the linked recipe. The
        // assembly condition uses Minecraft's structured ItemStack tag form.
        stack.putObject("tag").putObject("assembly_line_research")
            .put("research_id", key.id()).put("research_type", key.type());
      }
      return condition;
    }
  }

  List<Link> links(final EffectiveRecipeIndex index) {
    final var result = new ArrayList<Link>();
    for (final String type : List.of("gtceu:scanner", "gtceu:research_station"))
      index.findRecipesByType(ResourceLocation.parse(type)).forEach(recipe -> read(recipe).ifPresent(result::add));
    return List.copyOf(result);
  }

  Optional<Link> read(final RecipeDefinition recipe) {
    try {
      final var root = (ObjectNode) new GregTechRecipeMapper().object(recipe.rawJson());
      final boolean modern = root.path("outputs").has("gtceu:item");
      final String itemKey = modern ? "gtceu:item" : "item";
      final var inputs = root.path("inputs").path(itemKey);
      final var outputs = root.path("outputs").path(itemKey);
      if (inputs.size() != 2 || outputs.size() != 1) return Optional.empty();
      final var result = ingredient(outputs.path(0));
      final var carrier = ingredient(inputs.path(0));
      final var subject = ingredient(inputs.path(1));
      final var key = modern ? key(result.path("components").path("gtceu:research_item"))
          : new Key(snbt(result.path("nbt").asText(), "research_id"), snbt(result.path("nbt").asText(), "research_type"));
      if (key.id().isBlank() || key.type().isBlank() || item(subject).isBlank() || item(carrier).isBlank()
          || !item(carrier).equals(item(result))) return Optional.empty();
      return Optional.of(new Link(recipe, key, modern, root, carrier, subject, result));
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  Key key(final JsonNode entry, final boolean modern) {
    final var stack = entry.path(modern ? "data_item" : "dataItem");
    final var tag = modern ? stack.path("components").path("gtceu:research_item") : stack.path("tag").path("assembly_line_research");
    return new Key(entry.path(modern ? "research_id" : "researchId").asText(), tag.path("research_type").asText());
  }

  static String item(final JsonNode stack) {
    return stack.path("item").asText(stack.path("items").asText(stack.path("id").asText()));
  }

  Link fork(final Link original, final Link medium, final ResourceLocation parent, final ResourceLocation subject,
            final int duration, final long energy, final int cwu) {
    final var payload = original.payload().deepCopy();
    final String capability = original.capability("item");
    final var inputs = payload.withObjectProperty("inputs").withArray(capability);
    ((ObjectNode) inputs.get(0).get("content")).set("ingredient", medium.carrier().deepCopy());
    ((ObjectNode) ingredient(inputs.get(1))).put("item", subject.toString());
    final var output = (ObjectNode) (item(original.carrier()).equals(item(medium.carrier())) ? original : medium).result().deepCopy();
    final var revision = java.util.UUID.nameUUIDFromBytes((parent + "\n" + original.recipe().type().displayId()
        + "\n" + subject + "\n" + item(medium.carrier())
        + "\n" + duration + "\n" + energy + "\n" + cwu).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    final var key = new Key("mre_" + revision.toString().replace("-", ""), original.key().type());
    if (original.modern()) ((ObjectNode) output.path("components").path("gtceu:research_item"))
        .put("research_id", key.id()).put("research_type", key.type());
    else {
      final var matcher = snbtField("research_id").matcher(output.path("nbt").asText());
      if (!matcher.find()) throw new IllegalArgumentException("The legacy research tag could not be read");
      final String oldTag = output.path("nbt").asText();
      output.put("nbt", oldTag.substring(0, matcher.start(1)) + key.id() + oldTag.substring(matcher.end(1)));
    }
    ((ObjectNode) payload.path("outputs").path(capability).path(0).path("content")).set("ingredient", output);
    payload.put("duration", duration);
    final var tick = payload.withObjectProperty("tickInputs");
    setEnergy((ObjectNode) tick.path(original.capability("eu")).path(0), energy);
    if (original.station()) ((ObjectNode) tick.path(original.capability("cwu")).path(0)).put("content", cwu);
    final var id = new ResourceLocation(parent.namespace(), ResourceLocation.parse(original.recipe().type().displayId()).path()
        + "/mre_research/" + parent.path());
    final var source = original.modern()
        ? new dev.recipeeditor.integrations.gregtech.GregTech8Profile().draftSource(id.toString(), original.recipe().type().displayId())
        : new dev.recipeeditor.recipeengine.RecipeSource(dev.recipeeditor.registry.SourceType.LOCAL_RESOURCE, List.of(),
            java.nio.file.Path.of("unsaved-project.json"), "changes/" + id, "Assembly Line research draft");
    final var recipe = original.recipe();
    return read(new RecipeDefinition(id, recipe.type(), recipe.inputs(), recipe.outputs(), recipe.layout(), recipe.properties(),
        source, payload.toString(), recipe.status(), recipe.diagnostics()))
        .filter(link -> link.key().equals(key)).orElseThrow(() -> new IllegalArgumentException("Could not preserve the recorded research stack"));
  }

  JsonNode updateReference(final JsonNode original, final Link link) {
    final var replacement = link.reference();
    if (original == null) return replacement;
    final var merged = (ObjectNode) original.deepCopy();
    final var entry = (ObjectNode) merged.path("research").path(0);
    final JsonNode changed = replacement.path("research").path(0);
    final String id = link.modern() ? "research_id" : "researchId";
    final String data = link.modern() ? "data_item" : "dataItem";
    entry.set(id, changed.get(id));
    final var oldStack = (ObjectNode) entry.path(data);
    final var newStack = (ObjectNode) changed.path(data);
    if (!item(oldStack).equals(item(newStack))) entry.set(data, newStack);
    else {
      final String container = link.modern() ? "components" : "tag";
      final String field = link.modern() ? "gtceu:research_item" : "assembly_line_research";
      oldStack.withObjectProperty(container).set(field, newStack.path(container).get(field));
    }
    return merged;
  }

  private void setEnergy(final ObjectNode slot, final long energy) {
    if (slot.path("content") instanceof ObjectNode stack) stack.put("voltage", energy);
    else slot.put("content", energy);
  }

  private Key key(final JsonNode tag) {
    return new Key(tag.path("research_id").asText(), tag.path("research_type").asText());
  }

  private JsonNode ingredient(final JsonNode slot) {
    final var content = slot.path("content");
    return content.path("ingredient");
  }

  private String snbt(final String tag, final String field) {
    final var matcher = snbtField(field).matcher(tag);
    return matcher.find() ? matcher.group(1) : "";
  }

  private Pattern snbtField(final String field) {
    return Pattern.compile("(?:\"?" + field + "\"?)\\s*:\\s*[\"']([^\"']+)[\"']");
  }
}
