package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Set;

/**
 * Patches a known GT slot without rewriting unrelated codec fields.
 */
public final class GregTechSlotEditing {
  public String replace(final String raw, final String role, final String capability, final int index,
                        final int declaredLimit, final String selection, final int amount) {
    return replace(raw, role, capability, index, declaredLimit, selection, amount, null);
  }

  public String replace(final String raw, final String role, final String capability, final int index,
                        final int declaredLimit, final String selection, final int amount, final GregTechSlotChance chance) {
    return replace(raw, role, capability, index, declaredLimit, selection, amount, chance, false);
  }

  public String replace(final String raw, final String role, final String capability, final int index,
                        final int declaredLimit, final String selection, final int amount, final GregTechSlotChance chance,
                        final boolean arrayFluid) {
    return replace(raw, role, capability, index, declaredLimit, selection, amount, chance, arrayFluid, false);
  }

  public String replace(final String raw, final String role, final String capability, final int index,
                        final int declaredLimit, final String selection, final int amount, final GregTechSlotChance chance,
                        final boolean arrayFluid, final boolean gt8) {
    return replace(raw, role, capability, index, declaredLimit, selection, amount, chance, arrayFluid, gt8, null);
  }

  public String replace(final String raw, final String role, final String capability, final int index,
                        final int declaredLimit, final String selection, final int amount, final GregTechSlotChance chance,
                        final boolean arrayFluid, final boolean gt8, final GregTechAmountRange range) {
    return replace(raw, role, capability, index, declaredLimit, selection, amount, chance, arrayFluid, gt8, range, null);
  }

  public String replace(final String raw, final String role, final String capability, final int index,
                        final int declaredLimit, final String selection, final int amount, final GregTechSlotChance chance,
                        final boolean arrayFluid, final boolean gt8, final GregTechAmountRange range,
                        final GregTechComponentMatch components) {
    check(role, capability, index);
    if (amount < 1) throw new IllegalArgumentException("Amount must be positive");
    if (range != null && components != null) throw new IllegalArgumentException("Use either a quantity range or a simple component predicate");
    final var mapper = new GregTechRecipeMapper();
    final var reference = mapper.object(selection);
    if (reference.size() != 1 || !(reference.has("item") || reference.has("fluid") || reference.has("tag")))
      throw new IllegalArgumentException("Choose one registry reference; use Raw JSON for alternatives");
    final var root = (ObjectNode) mapper.object(raw).deepCopy();
    final var array = array(root, role, gt8 ? "gtceu:" + capability : capability);
    if (index > array.size() || index >= declaredLimit)
      throw new IllegalArgumentException("Target slot exceeds the captured capacity");
    final ObjectNode slot;
    if (index == array.size()) slot = root.objectNode();
    else {
      if (!array.get(index).isObject() || flat(array.get(index).path("content"), capability).isEmpty())
        throw new IllegalArgumentException("Complex existing content is preserved. Edit it explicitly in Raw JSON.");
      slot = (ObjectNode) array.get(index);
    }
    final var ref = root.objectNode();
    final String key = reference.has("tag") ? "tag" : capability;
    ref.set(key, reference.elements().next());
    final String original = flat(slot.path("content"), capability);
    final var declared = original.isEmpty() ? MissingNode.getInstance() : mapper.object(original);
    if (declared.has("nbt")) {
      if (!key.equals("item") || !ref.get(key).equals(declared.path(key)))
        throw new IllegalArgumentException("Use Raw JSON to replace the identity of a strict NBT ingredient.");
      if (amount != declared.path("amount").asInt()) ((ObjectNode) slot.get("content")).put("count", amount);
    } else if (!ref.get(key).equals(declared.path(key)) || amount != declared.path("amount").asInt()
        || !java.util.Objects.equals(range, range(slot.path("content")).orElse(null))
        || !java.util.Objects.equals(components, components(slot.path("content"), capability).orElse(null))) {
      if (gt8) {
        final var sized = root.objectNode();
        sized.set("ingredient", components != null ? components.encode(ref, capability, slot.path("content").path("ingredient"))
            : range == null ? ref : range.encode(ref));
        sized.put(capability.equals("fluid") ? "amount" : "count", range == null ? amount : 1);
        slot.set("content", sized);
      } else if (capability.equals("fluid")) {
        final var fluid = root.objectNode();
        fluid.put("amount", amount);
        fluid.set("value", slot.path("content").path("value").isArray() || arrayFluid ? root.arrayNode().add(ref) : ref);
        slot.set("content", fluid);
      } else if (amount != 1 || "gtceu:sized".equals(slot.path("content").path("type").asText())) {
        final var sized = root.objectNode();
        sized.put("type", "gtceu:sized");
        sized.put("count", amount);
        sized.set("ingredient", ref);
        slot.set("content", sized);
      } else slot.set("content", ref);
    }
    if (chance != null) {
      if (chance.input() != (role.equals("inputs") || role.equals("tickInputs")))
        throw new IllegalArgumentException("Chance policy does not match the slot role");
      if (gt8 && chance.boost() != 0)
        throw new IllegalArgumentException("GT8 Content does not encode tierChanceBoost");
      chance.write(slot);
    }
    if (index == array.size()) array.add(slot);
    return root.toString();
  }

  public java.util.Optional<GregTechComponentMatch> components(final JsonNode content, final String capability) {
    final var ingredient = content.path("ingredient");
    return GregTechComponentMatch.editable(ingredient, capability)
        ? java.util.Optional.of(new GregTechComponentMatch(ingredient.path("components").toString(),
            ingredient.path("strict").asBoolean())) : java.util.Optional.empty();
  }

  public java.util.Optional<GregTechAmountRange> range(final JsonNode content) {
    final var count = content.path(content.has("amount") ? "amount" : "count");
    return content.size() == 2 && count.isIntegralNumber() && count.intValue() == 1
        ? GregTechAmountRange.inspect(content.path("ingredient")) : java.util.Optional.empty();
  }

  public String replaceGt8Circuit(final String raw, final String role, final int index, final int limit, final int configuration) {
    if (!new GregTechCircuit().accepts(configuration) || !(role.equals("inputs") || role.equals("tickInputs")))
      throw new IllegalArgumentException("Expected an input circuit configuration from 0 to 32");
    final var root = (ObjectNode) new GregTechRecipeMapper().object(raw).deepCopy();
    final var entries = array(root, role, "gtceu:item");
    if (index < 0 || index > entries.size() || index >= limit)
      throw new IllegalArgumentException("Target slot exceeds the captured capacity");
    final ObjectNode slot;
    if (index == entries.size()) {
      slot = entries.addObject();
    } else {
      if (!(entries.get(index) instanceof ObjectNode existing) || flat(existing.path("content"), "item").isEmpty())
        throw new IllegalArgumentException("Complex existing content is preserved");
      slot = existing;
    }
    slot.put("chance", 0);
    slot.putObject("content").put("count", 1).putObject("ingredient")
        .put("type", GregTechCircuit.TYPE).put("configuration", configuration);
    return root.toString();
  }

  public String remove(final String raw, final String role, final String capability, final int index) {
    return remove(raw, role, capability, index, false);
  }

  public String remove(final String raw, final String role, final String capability, final int index, final boolean gt8) {
    check(role, capability, index);
    final var root = (ObjectNode) new GregTechRecipeMapper().object(raw).deepCopy();
    final var array = array(root, role, gt8 ? "gtceu:" + capability : capability);
    if (index >= array.size()) throw new IllegalArgumentException("No such occupied slot");
    array.remove(index);
    return root.toString();
  }

  public String moveTiming(final String raw, final String role, final String capability, final int index,
                           final int sharedLimit, final Integer tickLimit, final boolean gt8) {
    check(role, capability, index);
    final String target = switch (role) {
      case "inputs" -> "tickInputs";
      case "outputs" -> "tickOutputs";
      case "tickInputs" -> "inputs";
      default -> "outputs";
    };
    final String key = (gt8 ? "gtceu:" : "") + capability;
    final var root = (ObjectNode) new GregTechRecipeMapper().object(raw).deepCopy();
    final var source = array(root, role, key);
    if (index >= source.size()) throw new IllegalArgumentException("No such occupied slot");
    final var destination = array(root, target, key);
    if (destination.size() + source.size() > sharedLimit
        || target.startsWith("tick") && tickLimit != null && destination.size() >= tickLimit)
      throw new IllegalArgumentException("Target timing exceeds the captured machine capacity");
    final var entry = source.get(index);
    final int maximum = entry.path("maxChance").asInt(GregTechSlotChance.DEFAULT_MAXIMUM);
    final int chance = entry.path("chance").asInt(maximum);
    if (chance != 0 && chance != maximum
        && !chanceLogic(root, role, key).equals(chanceLogic(root, target, key)))
      throw new IllegalArgumentException("The two timing modes use different chance logic for this capability");
    destination.add(source.remove(index));
    if (source.isEmpty()) {
      final var group = (ObjectNode) root.get(role);
      group.remove(key);
      if (group.isEmpty()) root.remove(role);
    }
    return root.toString();
  }

  private JsonNode chanceLogic(final ObjectNode root, final String role, final String key) {
    return root.path(role.substring(0, role.length() - 1) + "ChanceLogics").path(key);
  }

  public String flat(final JsonNode content, final String capability) {
    if (!content.isObject()) return "";
    JsonNode reference = content;
    long amount = 1;
    if (capability.equals("fluid")) {
      if (content.size() != 2 || !content.path("amount").isIntegralNumber()
          || !(content.has("value") || content.has("ingredient"))) return "";
      amount = content.get("amount").asLong();
      reference = content.get(content.has("ingredient") ? "ingredient" : "value");
      if (reference.isArray() && reference.size() == 1) reference = reference.get(0);
    } else if (content.path("type").asText().equals("gtceu:sized") || !content.has("type") && content.has("ingredient")) {
      if (content.size() != (content.has("type") ? 3 : 2) || !content.path("count").isIntegralNumber() || !content.has("ingredient")) return "";
      amount = content.get("count").asLong();
      reference = content.get("ingredient");
    }
    final var range = range(content);
    if (range.isPresent()) {
      reference = reference.path("inner");
      amount = range.get().minimum();
    }
    if (GregTechComponentMatch.editable(reference, capability)) {
      final var holders = reference.path(capability + "s");
      final String holder = holders.isArray() ? holders.path(0).asText() : holders.asText();
      final var simple = JsonNodeFactory.instance.objectNode();
      reference = holder.startsWith("#") ? simple.put("tag", holder.substring(1)) : simple.put(capability, holder);
    }
    if (!reference.isObject() || amount < 1) return "";
    final boolean strict = capability.equals("item") && reference.path("type").asText().equals("forge:nbt")
        && reference.path("item").isTextual() && reference.has("nbt");
    if (!strict && reference.size() != 1) return "";
    if (strict && reference == content && reference.has("count")) {
      if (!reference.path("count").isIntegralNumber() || !reference.path("count").canConvertToInt()
          || reference.path("count").asInt() < 1) return "";
      amount = reference.path("count").asInt();
    }
    final String field = reference.has("tag") ? "tag" : capability;
    if (!reference.path(field).isTextual()) return "";
    final var data = new JsonNodeFactory(false).objectNode();
    data.put(field, reference.get(field).asText());
    data.put("amount", amount);
    if (strict) data.set("nbt", reference.get("nbt"));
    return data.toString();
  }

  private ArrayNode array(final ObjectNode root, final String role, final String capability) {
    if (!root.has(role)) root.putObject(role);
    final var group = root.get(role);
    if (!(group instanceof ObjectNode object)) throw new IllegalArgumentException("Expected " + role + " object");
    if (!object.has(capability)) object.putArray(capability);
    if (!(object.get(capability) instanceof ArrayNode array)) throw new IllegalArgumentException("Expected slot array");
    return array;
  }

  private void check(final String role, final String capability, final int index) {
    if (!Set.of("inputs", "outputs", "tickInputs", "tickOutputs").contains(role) || !Set.of("item", "fluid").contains(capability) || index < 0)
      throw new IllegalArgumentException("Unsupported machine slot");
  }
}
