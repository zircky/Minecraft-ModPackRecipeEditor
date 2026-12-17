package dev.recipeeditor.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Projects resource shapes and tracks the evidence behind each slot role. */
final class InferredRecipeSlots {
  private static final String SCALAR_REFERENCE = "$scalar";
  private static final String SCALAR_TAG = "$scalar-tag";
  private final Map<String, Map<String, RecipeRoleContracts.Rule>> contracts;

  InferredRecipeSlots() {
    this(RecipeRoleContracts.bundled());
  }

  InferredRecipeSlots(final Map<String, Map<String, RecipeRoleContracts.Rule>> contracts) {
    this.contracts = Map.copyOf(contracts);
  }

  Optional<RecipeMachineLayout> layout(final String raw) {
    return layout(raw, RecipeViewerRoles.EMPTY, "");
  }

  Optional<RecipeMachineLayout> layout(final String raw, final RecipeViewerRoles roles, final String id) {
    try {
      final var root = JsonParser.parseString(raw).getAsJsonObject();
      return layout(find(!root.has("type") && root.get("codecPayload") instanceof JsonObject payload ? payload : root, roles, id));
    } catch (com.google.gson.JsonParseException | IllegalStateException invalid) {
      return Optional.empty();
    }
  }
  record Step(String key, int index) {
    JsonElement get(final JsonElement node) {
      return key == null ? node.getAsJsonArray().get(index) : node.getAsJsonObject().get(key);
    }
  }

  enum Confidence { HIGH, LOW }

  // Codec acceptance of JSON mutations does not establish role. A provider must report a role explicitly.
  enum RoleSource { GENERAL_RULE, EXPLICIT_FIELD, SERIALIZER_CONTRACT, EMI_OR_CODEC, VIEWER_CONFLICT, USER_CONFIRMED }

  record Slot(String group, int index, List<Step> address, List<Step> valueAddress, List<Step> amountAddress,
              Direction role, SlotKind kind, Confidence confidence, RoleSource roleSource,
              String referenceKey, String amountKey, JsonElement display, String diagnostic) {
    Slot(final String group, final int index, final List<Step> address, final List<Step> valueAddress, final List<Step> amountAddress,
         final Direction role, final SlotKind kind, final Confidence confidence, final RoleSource roleSource,
         final String referenceKey, final String amountKey, final JsonElement display) {
      this(group, index, address, valueAddress, amountAddress, role, kind, confidence, roleSource, referenceKey, amountKey, display, "");
    }

    Slot withViewerRole(final Direction observed, final boolean confirmed, final String diagnostic) {
      return new Slot(role == observed ? group : group + " · " + observed, index, address, valueAddress, amountAddress,
          observed, kind, confirmed ? Confidence.HIGH : Confidence.LOW, RoleSource.EMI_OR_CODEC,
          referenceKey, amountKey, display, diagnostic);
    }
    Slot withRoleConflict(final String reason) {
      return new Slot(group, index, address, valueAddress, amountAddress, role, kind,
          Confidence.LOW, RoleSource.VIEWER_CONFLICT, referenceKey, amountKey, display, reason);
    }

    boolean roleConflict() {
      return roleSource == RoleSource.VIEWER_CONFLICT;
    }

    boolean pickable() {
      return !roleConflict() && !referenceKey.isEmpty() && !valueAddress.isEmpty();
    }

    boolean structuredEditable() {
      return !roleConflict() && !valueAddress.isEmpty()
          && (kind == SlotKind.BLOCK && referenceKey.isEmpty() || display.isJsonArray() || isComposite(display));
    }

    JsonElement valueIn(final String raw) {
      JsonElement value = JsonParser.parseString(raw);
      for (final var step : valueAddress) value = step.get(value);
      return value;
    }

    String replaceStructured(final String raw, final JsonElement value) {
      if (!structuredEditable()) throw new IllegalArgumentException("Slot cannot be edited as JSON");
      final var original = valueIn(raw);
      if (original.isJsonObject() != value.isJsonObject() || original.isJsonArray() != value.isJsonArray()
          || kind == SlotKind.BLOCK && (blockStateId(value).isEmpty()
              || value.getAsJsonObject().has("Properties") && !value.getAsJsonObject().get("Properties").isJsonObject()))
        throw new IllegalArgumentException("Keep the slot JSON shape and a valid block state");
      final var root = JsonParser.parseString(raw);
      JsonElement parent = root;
      for (final var step : valueAddress.subList(0, valueAddress.size() - 1)) parent = step.get(parent);
      final var last = valueAddress.getLast();
      if (last.key() == null) parent.getAsJsonArray().set(last.index(), value);
      else parent.getAsJsonObject().add(last.key(), value);
      return root.toString();
    }

    boolean editable() {
      return !roleConflict() && (confidence == Confidence.HIGH || roleSource == RoleSource.USER_CONFIRMED) && !referenceKey.isEmpty();
    }

    Slot withUserRole(final Direction selected) {
      if (roleConflict()) return this;
      return new Slot(role == selected ? group : group + " · " + selected, index, address, valueAddress, amountAddress,
          selected, kind, Confidence.LOW, RoleSource.USER_CONFIRMED, referenceKey, amountKey, display, diagnostic);
    }

    boolean hasExplicitFieldRole() {
      if (roleSource == RoleSource.EXPLICIT_FIELD) return true;
      if (roleSource != RoleSource.GENERAL_RULE) return false;
      String name = "";
      for (final var step : address) if (step.key() != null) name = step.key();
      final var field = generalField(name, false, false);
      return field != null && field.role() == role;
    }

    String roleHint() {
      if (roleConflict()) return diagnostic + " · read-only";
      if (roleSource == RoleSource.USER_CONFIRMED) return "Role confirmed by user"
          + (diagnostic.isEmpty() ? "" : " · " + diagnostic);
      if (!diagnostic.isEmpty()) return diagnostic;
      if (confidence == Confidence.LOW) return roleSource == RoleSource.SERIALIZER_CONTRACT
          ? "Role depends on recipe mode" : "Role unknown";
      final String source = roleSource == RoleSource.EMI_OR_CODEC ? "recipe viewer" : "serializer contract";
      final String restriction = referenceKey.isEmpty()
          ? isComposite(display) ? " · structured JSON slot" : " · read-only" : "";
      return "Role verified by " + source + restriction;
    }

    boolean amountOnly() {
      return referenceKey.equals("$implicit-fluid");
    }

    ResourceLocation reference() {
      if (amountOnly()) return ResourceLocation.parse(display.getAsJsonObject().get("fluid").getAsString());
      final String key = referenceKey.equals("id") || referenceKey.equals(SCALAR_REFERENCE)
          ? kind.name().toLowerCase(Locale.ROOT) : isTag() ? "tag" : referenceKey;
      return ResourceLocation.parse(display.getAsJsonObject().get(key).getAsString());
    }

    boolean isTag() {
      return referenceKey.equals("tag") || referenceKey.equals(SCALAR_TAG);
    }

    int amount() {
      return amountKey.isEmpty() ? 1 : display.getAsJsonObject().get(amountKey.equals("millibuckets") ? "amount" : amountKey).getAsInt();
    }

    String pointer() {
      return pointer(address);
    }

    String valuePointer() {
      return pointer(valueAddress);
    }

    private String pointer(final List<Step> path) {
      return path.stream().map(step -> "/" + (step.key() == null ? step.index()
          : step.key().replace("~", "~0").replace("/", "~1"))).collect(java.util.stream.Collectors.joining());
    }

    boolean allowsTag() {
      return isTag() || (referenceKey.equals("item") || referenceKey.equals("chemical")) && role == Direction.INPUT
          && !display.getAsJsonObject().has("type") && !display.getAsJsonObject().has("components")
          && !display.getAsJsonObject().has("nbt") && !display.getAsJsonObject().has("nbtSnbt");
    }

    String replace(final String raw, final ResourceLocation id, final int amount, final boolean tag) {
      if (!pickable() || tag && !allowsTag() || !tag && isTag() || amount < 1)
        throw new IllegalArgumentException("Unsupported reference change");
      final var root = JsonParser.parseString(raw);
      if (amountOnly()) {
        if (!reference().equals(id)) throw new IllegalArgumentException("Only the fluid amount can change");
        JsonElement parent = root;
        for (final var step : address.subList(0, address.size() - 1)) parent = step.get(parent);
        final var last = address.getLast();
        if (last.key() == null) parent.getAsJsonArray().set(last.index(), new JsonPrimitive(amount));
        else parent.getAsJsonObject().addProperty(last.key(), amount);
      } else if (referenceKey.equals(SCALAR_REFERENCE) || referenceKey.equals(SCALAR_TAG)) {
        final var parent = locate(root, valueAddress.subList(0, valueAddress.size() - 1));
        parent.addProperty(valueAddress.getLast().key(), id.toString());
      } else {
        final var object = locate(root, valueAddress);
        if (tag && !referenceKey.equals("tag")) object.remove(referenceKey);
        object.addProperty(tag ? "tag" : referenceKey, id.toString());
        if (!amountKey.isEmpty()) locate(root, amountAddress).addProperty(amountKey, amount);
      }
      return root.toString();
    }

    private JsonObject locate(final JsonElement root, final List<Step> path) {
      JsonElement value = root;
      for (final var step : path) value = step.get(value);
      return value.getAsJsonObject();
    }
  }

  private record Field(Direction role, SlotKind kind, Confidence confidence, RoleSource roleSource) {
    Field(final Direction role, final SlotKind kind) {
      this(role, kind, Confidence.LOW, RoleSource.GENERAL_RULE);
    }

    static Field explicit(final Direction role, final SlotKind kind) {
      return new Field(role, kind, Confidence.LOW, RoleSource.EXPLICIT_FIELD);
    }

    Field withKind(final SlotKind kind) { return new Field(role, kind, confidence, roleSource); }

    static Field fromRule(final RecipeRoleContracts.Rule rule) {
      return new Field(rule.role(), rule.kind(), rule.tentative() ? Confidence.LOW : Confidence.HIGH,
          RoleSource.SERIALIZER_CONTRACT);
    }
  }

  List<Slot> find(final JsonObject root) {
    final var result = new ArrayList<Slot>();
    final String serializer = root.get("type") instanceof JsonPrimitive id && id.isString() ? id.getAsString() : "";
    final var rules = contracts.getOrDefault(serializer, Map.of());
    final boolean pairedFluidRecipe = isPairedFluidRecipe(root);
    final boolean fluidBlockConversion = blockStateId(root.get("result")).isPresent()
        && fluidQuantity(root.get("output"));
    root.entrySet().forEach(entry -> {
      final var rule = rules.get(entry.getKey());
      final var path = List.of(new Step(entry.getKey(), -1));
      if (entry.getKey().equals("key") && root.get("pattern") instanceof JsonArray
          && entry.getValue() instanceof JsonObject symbols) {
        final var evidence = rule != null && rule.shape() == RecipeRoleContracts.Shape.PATTERN_KEYS
            ? Field.fromRule(rule) : new Field(Direction.INPUT, SlotKind.ITEM);
        addNamed(result, entry.getKey(), path, symbols, evidence);
        return;
      }
      if (entry.getKey().equals("pattern") && entry.getValue() instanceof JsonObject pattern
          && pattern.get("pattern") instanceof JsonArray && pattern.get("key") instanceof JsonObject symbols) {
        addNamed(result, "pattern", child(path, new Step("key", -1)), symbols,
            new Field(Direction.INPUT, SlotKind.ITEM));
        return;
      }
      final var chemical = mekanismChemicalField(root, entry.getKey(), entry.getValue());
      final var field = rule != null ? Field.fromRule(rule) : chemical != null ? chemical
          : generalField(entry.getKey(), pairedFluidRecipe, fluidBlockConversion);
      if (field == null) return;
      if (mineralOutputs(entry.getKey()) && !entry.getValue().isJsonArray()) return;
      if (entry.getValue() instanceof JsonPrimitive scalar && scalar.isString() && field.kind() != null) {
        try {
          final var display = new JsonObject();
          final boolean fluidTag = field.kind() == SlotKind.FLUID && fieldKey(entry.getKey()).equals("fluidtag");
          display.addProperty(fluidTag ? "tag" : field.kind().name().toLowerCase(Locale.ROOT), ResourceLocation.parse(scalar.getAsString()).toString());
          final String reference = fluidTag ? SCALAR_TAG
              : isReagent(entry.getKey()) || fieldKey(entry.getKey()).equals("mold") ? SCALAR_REFERENCE : "";
          result.add(new Slot(entry.getKey(), 0, path, path, path, field.role(), field.kind(), field.confidence(), field.roleSource(), reference, "", display));
        } catch (IllegalArgumentException invalid) { /* Unknown scalar remains in Raw JSON. */ }
      } else if (entry.getValue() instanceof JsonArray entries) {
        if (entry.getKey().equals("ingredient")) {
          add(result, entry.getKey(), 0, path, field, entries, true);
        } else {
          final boolean mineralOutputs = mineralOutputs(entry.getKey());
          for (int i = 0; i < entries.size() && i < 256; i++) {
            final var value = entries.get(i);
            if (mineralOutputs && (!(value instanceof JsonObject mineral) || !(mineral.get("output") instanceof JsonObject)
                || !(mineral.get("chance") instanceof JsonPrimitive chance) || !chance.isNumber())) continue;
            add(result, entry.getKey(), i, child(path, new Step(null, i)), field, value, true);
          }
        }
      } else {
        if (entry.getValue() instanceof JsonObject map) {
          if (rule != null && rule.shape() == RecipeRoleContracts.Shape.NAMED_FIELDS) {
            addContractChildren(result, entry.getKey(), path, map, rule);
            return;
          }
          if (addRoleGroups(result, entry.getKey(), path, field, map)) return;
          if (entry.getKey().equals("ingredients") && map.size() != 0 && !map.has("ingredient")
              && map.entrySet().stream().allMatch(child -> child.getValue().isJsonObject() || child.getValue().isJsonArray())) {
            addNamed(result, entry.getKey(), path, map, field);
            return;
          }
        }
        add(result, entry.getKey(), 0, path, field, entry.getValue(), true);
      }
    });
    return List.copyOf(result);
  }

  List<Slot> find(final JsonObject root, final RecipeViewerRoles roles, final String id) {
    return find(root, roles, id, false);
  }

  List<Slot> find(final JsonObject root, final RecipeViewerRoles roles, final String id, final boolean creating) {
    final String serializer = root.get("type") instanceof JsonPrimitive value && value.isString() ? value.getAsString() : "";
    return find(root).stream().map(roles.forRecipe(serializer, id, creating)).toList();
  }

  private void addNamed(final List<Slot> slots, final String group, final List<Step> path,
                        final JsonObject entries, final Field field) {
    int index = 0;
    for (final var entry : entries.entrySet())
      add(slots, group, index++, child(path, new Step(entry.getKey(), -1)), field, entry.getValue(), false);
  }

  private void addContractChildren(final List<Slot> slots, final String group, final List<Step> path,
                                   final JsonObject map, final RecipeRoleContracts.Rule rule) {
    int index = 0;
    for (final var entry : map.entrySet()) {
      final var childRule = rule.children().get(entry.getKey());
      if (childRule == null) continue;
      final var field = Field.fromRule(childRule);
      final var nested = child(path, new Step(entry.getKey(), -1));
      if (entry.getValue() instanceof JsonArray array) {
        for (int i = 0; i < array.size() && i < 256; i++)
          add(slots, group, index++, child(nested, new Step(null, i)), field, array.get(i), false);
      } else {
        add(slots, group, index++, nested, field, entry.getValue(), false);
      }
    }
  }

  private boolean addRoleGroups(final List<Slot> slots, final String role, final List<Step> path,
                                final Field field, final JsonObject map) {
    boolean found = false;
    for (final var channel : map.entrySet()) {
      final String key = channel.getKey();
      final SlotKind kind = switch (key.substring(key.lastIndexOf(':') + 1)) {
        case "item" -> SlotKind.ITEM;
        case "fluid" -> SlotKind.FLUID;
        case "block" -> SlotKind.BLOCK;
        default -> null;
      };
      if (kind == null || field.kind() != null && kind != field.kind() || !(channel.getValue() instanceof JsonArray entries)) continue;
      final var channelPath = child(path, new Step(key, -1));
      final String group = role + " · " + key;
      for (int index = 0; index < entries.size() && index < 256; index++) {
        if (!(entries.get(index) instanceof JsonObject wrapper) || !wrapper.has("content")) continue;
        found = true;
        final var outer = child(channelPath, new Step(null, index));
        final var contentPath = child(outer, new Step("content", -1));
        final var content = wrapper.get("content");
        if (!(content instanceof JsonObject body) || !body.has("ingredient")) {
          add(slots, group, index, outer, contentPath, field.withKind(kind), content, false);
          continue;
        }
        final var inner = child(contentPath, new Step("ingredient", -1));
        final var inferred = new ArrayList<Slot>();
        add(inferred, group, index, outer, inner, field.withKind(kind), body.get("ingredient"), false);
        final String amount = kind == SlotKind.FLUID ? "amount" : "count";
        for (final var slot : inferred) {
          if (!slot.referenceKey().isEmpty() && body.has(amount) && editableAmount(body.get(amount))) {
            final var display = slot.display().getAsJsonObject().deepCopy();
            display.add(amount, body.get(amount).deepCopy());
            slots.add(new Slot(group, index, outer, slot.valueAddress(), contentPath, field.role(), kind, field.confidence(), field.roleSource(),
                slot.referenceKey(), amount, display));
          } else slots.add(slot);
        }
      }
    }
    return found;
  }

  Optional<RecipeMachineLayout> layout(final List<Slot> slots) {
    if (slots.isEmpty()) return Optional.empty();
    final var grouped = new LinkedHashMap<String, List<Slot>>();
    for (final var slot : slots) grouped.computeIfAbsent(slot.group(), ignored -> new ArrayList<>()).add(slot);
    final var groups = grouped.entrySet().stream().map(entry -> new RecipeMachineLayout.Group(entry.getKey(),
        entry.getValue().getFirst().role(), entry.getValue().stream().map(slot -> new RecipeMachineLayout.Slot(
            slot.kind(), slot.group() + " " + (slot.index() + 1), slot.display().toString(), slot.index(),
            slot.roleHint(),
            "")).toList())).toList();
    return Optional.of(new RecipeMachineLayout(RecipeMachineLayout.Style.LINEAR, groups, Map.of(), Optional.empty()));
  }

  private void add(final List<Slot> slots, final String group, final int index, final List<Step> path,
                   final Field field, final JsonElement value, final boolean unwrap) {
    add(slots, group, index, path, path, field, value, unwrap);
  }

  private void add(final List<Slot> slots, final String group, final int index, final List<Step> address,
                   final List<Step> path, final Field field, final JsonElement value, final boolean unwrap) {
    if (path.size() > 8) return;
    if (value instanceof JsonArray choices) {
      final var alternatives = new ArrayList<Slot>();
      for (int i = 0; i < choices.size() && i < 256; i++)
        add(alternatives, group, index, address, child(path, new Step(null, i)), field, choices.get(i), false);
      if (alternatives.size() == 1 && choices.size() == 1) slots.add(alternatives.getFirst());
      else if (!alternatives.isEmpty() && alternatives.size() == choices.size()) {
        final var kind = alternatives.getFirst().kind();
        if (alternatives.stream().allMatch(slot -> slot.kind() == kind)) {
          final var display = new JsonArray();
          alternatives.forEach(slot -> display.add(slot.display()));
          slots.add(new Slot(group, index, address, path, path, field.role(), kind, field.confidence(), field.roleSource(), "", "", display));
        }
      }
      return;
    }
    if (!(value instanceof JsonObject object)) return;
    if (field.role() == Direction.OUTPUT && (field.kind() == null || field.kind() == SlotKind.BLOCK)) {
      final var block = blockStateId(object);
      if (block.isPresent()) {
        final var display = object.deepCopy();
        display.add("block", display.remove("Name"));
        final String note = block.orElseThrow().equals("minecraft:air")
            ? "Air denotes no replacement block" : "Block state identity is not available from item viewer evidence";
        slots.add(new Slot(group, index, address, path, path, field.role(), SlotKind.BLOCK,
            Confidence.LOW, RoleSource.EXPLICIT_FIELD, "", "", display, note));
        return;
      }
    }
    if (isComposite(object)) {
      final var kind = field.kind() == null ? SlotKind.ITEM : field.kind();
      slots.add(new Slot(group, index, address, path, path, field.role(), kind, field.confidence(), field.roleSource(), "", "", object.deepCopy()));
      return;
    }
    final var keys = List.of("item", "fluid", "chemical", "block", "tag", "id").stream().filter(object::has).toList();
    if (keys.isEmpty() && unwrap && object.get("ingredient") instanceof JsonObject ingredient) {
      final var hint = object.has("millibuckets") ? field.withKind(SlotKind.FLUID) : field;
      add(slots, group, index, address, child(path, new Step("ingredient", -1)), hint, ingredient, false);
      return;
    }
    if (keys.isEmpty() && object.get("basePredicate") instanceof JsonObject predicate) {
      addCountedPredicate(slots, group, index, address, path, field, object, predicate);
      return;
    }
    if (keys.isEmpty() && field.role() == Direction.OUTPUT && object.get("output") instanceof JsonObject stack) {
      add(slots, group, index, address, child(path, new Step("output", -1)), field, stack, false);
      return;
    }
    if (keys.size() != 1) return;
    final String key = keys.getFirst();
    if (key.equals("item") && object.get(key) instanceof JsonObject stack && field.role() == Direction.OUTPUT) {
      add(slots, group, index, address, child(path, new Step("item", -1)), field.withKind(SlotKind.ITEM), stack, false);
      return;
    }
    if (!(object.get(key) instanceof JsonPrimitive reference) || !reference.isString()) return;
    try {
      ResourceLocation.parse(reference.getAsString());
    } catch (IllegalArgumentException invalid) {
      return;
    }
    final String type = object.get("type") instanceof JsonPrimitive discriminator ? discriminator.getAsString() : "";
    final boolean fluidEvidence = type.equals("neoforge:tag") || type.equals("neoforge:single")
        || object.has("millibuckets") || field.kind() == SlotKind.FLUID
        || group.equals("results") && key.equals("id") && object.has("amount");
    if ((key.equals("id") || key.equals("tag")) && object.has("amount") && !fluidEvidence && field.kind() != SlotKind.CHEMICAL) return;
    final var kind = switch (key) {
      case "item" -> SlotKind.ITEM;
      case "fluid" -> SlotKind.FLUID;
      case "chemical" -> SlotKind.CHEMICAL;
      case "block" -> SlotKind.BLOCK;
      default -> field.kind() != null ? field.kind() : type.equals("neoforge:block_tag") ? SlotKind.BLOCK
          : fluidEvidence ? SlotKind.FLUID : SlotKind.ITEM;
    };
    if (field.kind() != null && field.kind() != kind) return;
    final String amountKey = kind == SlotKind.CHEMICAL ? "amount"
        : kind == SlotKind.FLUID ? object.has("millibuckets") ? "millibuckets" : "amount" : "count";
    if (object.has(amountKey) && !positiveInteger(object.get(amountKey))) return;
    final var display = object.deepCopy();
    if (key.equals("id")) {
      display.add(kind.name().toLowerCase(Locale.ROOT), display.remove(key));
    }
    if (amountKey.equals("millibuckets")) display.add("amount", display.remove(amountKey));
    final boolean amountEditable = object.has(amountKey) && editableAmount(object.get(amountKey));
    slots.add(new Slot(group, index, address, path, path, field.role(), kind, field.confidence(), field.roleSource(), key, amountEditable ? amountKey : "", display));
  }

  private void addCountedPredicate(final List<Slot> slots, final String group, final int index, final List<Step> address,
                                   final List<Step> path, final Field field, final JsonObject wrapper, final JsonObject predicate) {
    final var predicatePath = child(path, new Step("basePredicate", -1));
    if (!wrapper.has("count")) {
      add(slots, group, index, address, predicatePath, field.withKind(SlotKind.ITEM), predicate, false);
      return;
    }
    if (!positiveInteger(wrapper.get("count")) || predicate.has("count")) return;
    final var nested = new ArrayList<Slot>(1);
    add(nested, group, index, address, predicatePath, field.withKind(SlotKind.ITEM), predicate, false);
    for (final var slot : nested) {
      if (!(slot.display() instanceof JsonObject display)) continue;
      final var label = display.deepCopy();
      label.add("count", wrapper.get("count").deepCopy());
      slots.add(new Slot(group, index, address, slot.valueAddress(), path, slot.role(), slot.kind(),
          slot.confidence(), slot.roleSource(), slot.referenceKey(),
          slot.referenceKey().isEmpty() || !editableAmount(wrapper.get("count")) ? "" : "count", label));
    }
  }

  static boolean isComposite(final JsonElement value) {
    if (!(value instanceof JsonObject object) || !(object.get("type") instanceof JsonPrimitive type)) return false;
    return switch (type.getAsString()) {
      case "neoforge:intersection", "neoforge:compound" -> object.get("children") instanceof JsonArray children && !children.isEmpty();
      case "neoforge:difference" -> object.has("base") && object.has("subtracted");
      case "neoforge:components" -> object.has("items") && object.get("components") instanceof JsonObject;
      default -> false;
    };
  }

  static boolean containsCompositeSelector(final JsonElement value) {
    if (isComposite(value)) return true;
    if (!(value instanceof JsonObject object)) return false;
    final var content = object.get("content");
    if (isComposite(content) || content instanceof JsonObject wrapper && isComposite(wrapper.get("ingredient"))) return true;
    return isComposite(object.get("ingredient")) || isComposite(object.get("item"));
  }

  private boolean editableAmount(final JsonElement value) {
    return positiveInteger(value) && value.getAsBigDecimal().compareTo(java.math.BigDecimal.valueOf(1_000_000)) <= 0;
  }

  private boolean positiveInteger(final JsonElement value) {
    if (!(value instanceof JsonPrimitive primitive) || !primitive.isNumber()) return false;
    final var decimal = primitive.getAsBigDecimal().stripTrailingZeros();
    return decimal.signum() > 0 && decimal.scale() <= 0;
  }

  private List<Step> child(final List<Step> path, final Step step) {
    final var address = new ArrayList<>(path);
    address.add(step);
    return List.copyOf(address);
  }

  private static String fieldKey(final String name) {
    return name.replace("_", "").toLowerCase(Locale.ROOT);
  }

  private static boolean isReagent(final String name) {
    final String key = fieldKey(name);
    return key.equals("leftreagent") || key.equals("rightreagent");
  }

  private boolean isPairedFluidRecipe(final JsonObject root) {
    return root.get("left_reagent") instanceof JsonPrimitive left && left.isString()
        && root.get("right_reagent") instanceof JsonPrimitive right && right.isString()
        && fluidQuantity(root.get("input")) && fluidQuantity(root.get("output"));
  }

  private boolean fluidQuantity(final JsonElement value) {
    return value instanceof JsonObject stack && positiveInteger(stack.get("amount"))
        && (stack.has("fluid") || stack.has("tag") || stack.has("id"))
        && !stack.has("item") && !stack.has("count");
  }

  private static Optional<String> blockStateId(final JsonElement value) {
    if (!(value instanceof JsonObject state) || !(state.get("Name") instanceof JsonPrimitive name)
        || !name.isString() || state.size() != (state.has("Properties") ? 2 : 1)
        || state.has("Properties") && (!(state.get("Properties") instanceof JsonObject properties)
            || properties.asMap().values().stream().anyMatch(property -> !(property instanceof JsonPrimitive text) || !text.isString())))
      return Optional.empty();
    try {
      return Optional.of(ResourceLocation.parse(name.getAsString()).toString());
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private static Field generalField(final String name, final boolean pairedFluidRecipe, final boolean fluidBlockConversion) {
    final String key = fieldKey(name);
    if (isReagent(name)) return new Field(Direction.INPUT, SlotKind.ITEM);
    if (pairedFluidRecipe && key.equals("input")) return new Field(Direction.INPUT, SlotKind.FLUID);
    if ((pairedFluidRecipe || fluidBlockConversion) && key.equals("output"))
      return Field.explicit(Direction.OUTPUT, SlotKind.FLUID);
    return switch (key) {
      case "input", "inputs", "ingredient", "ingredients", "iteminput", "iteminputs", "additives" ->
          new Field(Direction.INPUT, null);
      case "output", "outputs", "result", "results", "mainoutput", "itemoutput", "itemoutputs" ->
          new Field(Direction.OUTPUT, null);
      case "secondaryoutput", "secondaryoutputs", "strippingsecondaries", "secondaries", "slag" ->
          Field.explicit(Direction.OUTPUT, null);
      case "ores", "spoils" -> Field.explicit(Direction.OUTPUT, SlotKind.ITEM);
      case "mold", "soil" -> Field.explicit(Direction.AUXILIARY, SlotKind.ITEM);
      case "tickinputs" -> new Field(Direction.INPUT, null);
      case "tickoutputs" -> new Field(Direction.OUTPUT, null);
      case "catalyst", "catalysts", "tool", "tools" -> new Field(Direction.AUXILIARY, null);
      case "fluid", "inputfluid", "inputfluids", "fluidinput", "fluidinputs" -> new Field(Direction.INPUT, SlotKind.FLUID);
      case "fluidtag" -> Field.explicit(Direction.INPUT, SlotKind.FLUID);
      case "outputfluid", "outputfluids", "fluidoutput", "fluidoutputs" -> new Field(Direction.OUTPUT, SlotKind.FLUID);
      default -> null;
    };
  }

  private static Field mekanismChemicalField(final JsonObject recipe, final String name, final JsonElement value) {
    if (!(recipe.get("type") instanceof JsonPrimitive id) || !id.isString()
        || !id.getAsString().startsWith("mekanism:") || !(value instanceof JsonObject stack) || !stack.has("amount")) return null;
    final String machine = id.getAsString().substring("mekanism:".length());
    if (name.endsWith("chemical_input") || name.endsWith("input") && stack.has("chemical"))
      return Field.explicit(Direction.INPUT, SlotKind.CHEMICAL);
    if (name.endsWith("chemical_output")) return Field.explicit(Direction.OUTPUT, SlotKind.CHEMICAL);
    if (name.equals("input") && (machine.equals("activating") || machine.equals("centrifuging") || machine.equals("crystallizing")))
      return Field.explicit(Direction.INPUT, SlotKind.CHEMICAL);
    if (name.equals("output") && switch (machine) {
      case "activating", "centrifuging", "chemical_conversion", "chemical_infusing", "dissolution", "oxidizing",
           "pigment_extracting", "pigment_mixing", "washing" -> true;
      default -> false;
    }) return Field.explicit(Direction.OUTPUT, SlotKind.CHEMICAL);
    if (name.equals("input") && (machine.equals("evaporating") || machine.equals("separating")))
      return Field.explicit(Direction.INPUT, SlotKind.FLUID);
    if (name.equals("output") && machine.equals("evaporating")) return Field.explicit(Direction.OUTPUT, SlotKind.FLUID);
    return null;
  }

  private static boolean mineralOutputs(final String field) {
    return fieldKey(field).equals("ores") || fieldKey(field).equals("spoils");
  }
}
