package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechSlotChance;
import dev.recipeeditor.integrations.gregtech.GregTechAmountRange;
import dev.recipeeditor.integrations.gregtech.GregTechComponentMatch;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.editor.RecipeFormService;
import dev.recipeeditor.registry.*;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Resource evidence picker; Vanilla inputs have one item per occupied slot, not a made-up count field.
 */
public final class IngredientPicker extends Dialog<IngredientPicker.Selection> {
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(IngredientPicker.class);
  private final TextField chancePercent = new TextField();
  private final Label chanceError = new Label();

  void percentage(final SlotChance chance) {
    if (!chance.known()) return;
    chancePercent.setId("slot-chance-percent");
    chancePercent.setText(chance.text());
    chancePercent.setPrefColumnCount(7);
    chanceError.getStyleClass().add("error");
    final var row = new HBox(8, new Label("Chance (%)"), chancePercent, chanceError);
    row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
    ((VBox) getDialogPane().getContent()).getChildren().add(row);
    getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
      try {
        chance.encode(chancePercent.getText());
        chanceError.setText("");
      } catch (IllegalArgumentException invalid) {
        chanceError.setText(invalid.getMessage());
        event.consume();
      }
    });
  }

  String percentage() { return chancePercent.getText(); }

  public record Selection(ResourceLocation id, boolean tag, int amount, String json, GregTechSlotChance chance,
                          GregTechAmountRange range, GregTechComponentMatch components, boolean perTick) {
  }

  record Timing(boolean perTick, boolean canSwitch) {
    CheckBox control() {
      final var control = new CheckBox("Per tick");
      control.setId("ingredient-per-tick");
      control.setSelected(perTick);
      control.setDisable(!canSwitch);
      return control;
    }
  }

  static Optional<Boolean> editTiming(final Window owner, final boolean fluid, final Timing timing, final String ingredient) {
    final var dialog = new Dialog<Boolean>();
    dialog.initOwner(owner);
    new UiTheme().apply(dialog.getDialogPane());
    dialog.setTitle(fluid ? "Pick fluid reference" : "Pick ingredient");
    final var raw = new TextArea(ingredient);
    raw.setEditable(false);
    raw.setPrefRowCount(6);
    final var perTick = timing.control();
    dialog.getDialogPane().setContent(new VBox(8, new Label("Existing ingredient"), raw, perTick));
    dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
    dialog.setResultConverter(button -> button == ButtonType.OK ? perTick.isSelected() : null);
    return dialog.showAndWait();
  }

  public IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag, final boolean allowAmount) {
    this(owner, result, kind, allowTag, allowAmount, "");
  }

  public IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag, final boolean allowAmount, final String initialJson) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us");
  }

  IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag, final boolean allowAmount, final String initialJson, final String language) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, language, null);
  }

  IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag,
                   final boolean allowAmount, final String initialJson, final String language, final GregTechSlotChance chance) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, language, chance, false, null, null);
  }

  IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag,
                   final boolean allowAmount, final String initialJson, final String language, final GregTechSlotChance chance,
                   final boolean gt8, final GregTechAmountRange initialRange, final GregTechComponentMatch initialComponents) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, language, chance, gt8, initialRange, initialComponents, null);
  }

  IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag,
                   final boolean allowAmount, final String initialJson, final String language, final GregTechSlotChance chance,
                   final boolean gt8, final GregTechAmountRange initialRange, final GregTechComponentMatch initialComponents,
                   final Timing timing) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, language, chance, gt8, initialRange, initialComponents,
        timing, 1_000_000, false, false);
  }

  IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag,
                   final boolean allowAmount, final String initialJson, final String language, final int amountLimit, final boolean tagOnly) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, language, null, false, null, null, null, amountLimit, tagOnly, true);
  }

  private IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag,
                           final boolean allowAmount, final String initialJson, final String language, final GregTechSlotChance chance,
                           final boolean gt8, final GregTechAmountRange initialRange, final GregTechComponentMatch initialComponents,
                           final Timing timing, final int amountLimit, final boolean tagOnly, final boolean singleReference) {
    initOwner(owner);
    new UiTheme().apply(getDialogPane());
    setTitle(chance != null && !chance.input() ? (kind == ResourceKind.FLUID ? "Pick fluid result" : "Pick result")
        : kind == ResourceKind.FLUID ? "Pick fluid reference" : kind == ResourceKind.CHEMICAL ? "Pick chemical reference" : "Pick ingredient");
    setResizable(true);
    final var search = new TextField();
    search.setPromptText("Search name / ID");
    search.setId("ingredient-search");
    final var mods = new ComboBox<String>();
    mods.setAccessibleText("Installed mod filter");
    mods.getItems().add("All mods");
    final var filters = new ModFilterCells();
    mods.getItems().addAll(filters.resourceIds(result.installedMods(), result.registry().entries(kind).stream(), true));
    filters.install(mods, result.installedMods(), () -> true);
    mods.getSelectionModel().selectFirst();
    final var textures = new TextureResourceService();
    final var resourceNames = new ResourceBrowserViewModel(result.registry());
    addEventHandler(javafx.scene.control.DialogEvent.DIALOG_HIDDEN, event -> textures.close());
    final var id = new TextField();
    id.setPromptText("namespace:path");
    id.setId("ingredient-id");
    id.setEditable(false);
    final var state = new IngredientIdentity(result, kind, allowTag);
    final var exactId = new javafx.beans.property.SimpleStringProperty("");
    final var picked = new javafx.beans.property.SimpleObjectProperty<ResourceLocation>();
    final var tags = new ComboBox<ResourceLocation>();
    tags.setId("ingredient-tags");
    tags.setPromptText("Select a tag");
    final var globalTags = new CheckBox("Browse all tags");
    globalTags.setId("ingredient-global-tags");
    globalTags.setDisable(tagOnly);
    final var membership = new Label();
    membership.setId("ingredient-tag-membership");
    final var validation = new Label();
    validation.setWrapText(true);
    validation.setId("ingredient-validation");
    final String exactMode = switch (kind) {
      case FLUID -> "Exact Fluid";
      case CHEMICAL -> "Exact Chemical";
      case BLOCK -> "Exact Block";
      default -> "Exact Item";
    };
    final var mode = new ComboBox<String>();
    mode.setId("ingredient-mode");
    if (!tagOnly) mode.getItems().add(exactMode);
    if (allowTag) mode.getItems().add("Tag");
    mode.getSelectionModel().selectFirst();
    final var tag = new CheckBox();
    tag.selectedProperty().bind(mode.valueProperty().isEqualTo("Tag"));
    final var variants = new FlowPane(6, 6);
    variants.setPrefWrapLength(500);
    final var amount = new Spinner<Integer>(1, amountLimit, 1);
    amount.setId("ingredient-amount");
    amount.setEditable(true);
    amount.setDisable(!allowAmount);
    final var selection = new IngredientSelectionModel(initialJson);
    final var choices = new ListView<String>(FXCollections.observableArrayList(selection.choices()));
    choices.setPrefHeight(85);
    final boolean[] changed = {false};
    final boolean[] loading = {false};
    final var applyChoice = new Button("Replace selected alternative");
    applyChoice.setDisable(!allowTag);
    final var removeChoice = new Button("Remove selected alternative");
    removeChoice.setDisable(!allowTag);
    final var addChoice = new Button("Add current ID as an alternative");
    addChoice.setDisable(!allowTag);
    final var error = new Label();
    error.getStyleClass().add("validation-error");
    final var chanceControls = chance == null ? null : new ChanceControls(chance, !gt8);
    final var range = new CheckBox("Random quantity");
    final var maximum = new TextField(initialRange == null ? "" : Integer.toString(initialRange.maximum()));
    final var componentJson = new TextArea(initialComponents == null ? "" : initialComponents.json());
    componentJson.setPromptText("Data-component predicate JSON");
    componentJson.setPrefRowCount(3);
    final var strictComponents = new CheckBox("Exact component values");
    strictComponents.setSelected(initialComponents != null && initialComponents.strict());
    range.setSelected(initialRange != null);
    maximum.disableProperty().bind(range.selectedProperty().not());
    final CheckBox perTick = timing == null ? new CheckBox() : timing.control();
    final var heading = new HBox(6, search);
    HBox.setHgrow(search, Priority.ALWAYS);
    final var clear = new Button("×");
    clear.setAccessibleText("Clear search");
    clear.setTooltip(new Tooltip("Clear search"));
    clear.setOnAction(event -> {
      search.clear();
      search.requestFocus();
    });
    mods.setPrefWidth(138);
    final var preferences = java.util.prefs.Preferences.userNodeForPackage(IngredientPicker.class);
    final var displayMode = new ComboBox<String>(FXCollections.observableArrayList("Icons", "Names"));
    displayMode.setValue(preferences.getBoolean("ingredientGridNames", false) ? "Names" : "Icons");
    displayMode.setAccessibleText("Resource display mode");
    heading.getChildren().addAll(clear, mods, displayMode);
    final var details = new HBox(8);
    details.getStyleClass().add("ingredient-selection-details");
    final var fields = new VBox(6);
    if (chanceControls != null) fields.getChildren().add(chanceControls);
    final var identity = new VBox(4, new Label("Resource location"), id);
    HBox.setHgrow(identity, Priority.ALWAYS);
    final var spec = new HBox(8);
    if (timing == null || allowTag) spec.getChildren().add(new VBox(4, new Label("Ingredient mode"), mode));
    spec.getChildren().add(identity);
    if (allowAmount) {
      final var amountLabel = new Label("Amount");
      amountLabel.setId("ingredient-amount-unit");
      if (kind == ResourceKind.FLUID) amountLabel.textProperty().bind(javafx.beans.binding.Bindings.when(perTick.selectedProperty())
          .then("Amount (mB/t)").otherwise("Amount (mB)"));
      amount.setPrefWidth(106);
      spec.getChildren().add(new VBox(4, amountLabel, amount));
    }
    fields.getChildren().add(spec);
    if (timing != null && (timing.canSwitch() || timing.perTick())) fields.getChildren().add(perTick);
    if (gt8) {
      if (initialRange != null) amount.getValueFactory().setValue(initialRange.minimum());
      fields.getChildren().add(new HBox(8, range, new Label("Maximum"), maximum));
      final var components = new TitledPane("Data components", new VBox(6, componentJson, strictComponents));
      components.setExpanded(initialComponents != null);
      fields.getChildren().add(components);
    }
    final var originalStack = RecipeSlotContent.parse(initialJson);
    if (!originalStack.nbt().isBlank() || !originalStack.components().isBlank()) {
      final var variant = new TextArea((originalStack.nbt().isBlank() ? "" : "NBT\n" + originalStack.nbt())
          + (originalStack.components().isBlank() ? "" : "\nData components\n" + originalStack.components()));
      variant.setEditable(false);
      variant.setWrapText(true);
      variant.setPrefRowCount(3);
      final var detailsPane = new TitledPane("Original stack data", variant);
      detailsPane.setExpanded(false);
      fields.getChildren().add(detailsPane);
    }
    if (allowTag) {
      fields.getChildren().addAll(globalTags, membership, tags, variants);
      if (!singleReference) fields.getChildren().addAll(choices, new HBox(8, applyChoice, addChoice, removeChoice));
    }
    final var fieldScroll = new ScrollPane(fields);
    fieldScroll.setFitToWidth(true);
    fieldScroll.setPrefViewportHeight(chanceControls == null ? 180 : 248);
    final var catalog = new IngredientGrid(entry -> resourceTile(entry, result, textures, resourceNames, language,
        exactId, tag, choices, displayMode.getValue().equals("Names")), entry -> {
      picked.set(null);
      picked.set(entry.id());
    });
    catalog.named(displayMode.getValue().equals("Names"));
    displayMode.valueProperty().addListener((o, a, b) -> {
      preferences.putBoolean("ingredientGridNames", "Names".equals(b));
      catalog.named("Names".equals(b));
    });
    final var box = new VBox(7, heading, catalog, details, fieldScroll, validation, error);
    box.setPadding(new Insets(10));
    VBox.setVgrow(catalog, Priority.ALWAYS);
    getDialogPane().setPrefSize(650, chanceControls == null ? 640 : 715);
    getDialogPane().getStyleClass().add("ingredient-picker");
    error.setWrapText(true);
    error.visibleProperty().bind(error.textProperty().isNotEmpty());
    error.managedProperty().bind(error.visibleProperty());
    getDialogPane().setContent(box);
    getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    final var resourceSearch = new RegistrySearchService(result.registry());
    final var all = result.registry().entries(kind).stream().filter(entry -> renderableIngredient(result, entry)).toList();
    final var searchDelay = new javafx.animation.PauseTransition(javafx.util.Duration.millis(100));
    final var searchWorker = java.util.concurrent.Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    final var pending = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
    final var searchRevision = new java.util.concurrent.atomic.AtomicLong();
    final Runnable filter = () -> {
      final String mod = mods.getSelectionModel().getSelectedIndex() <= 0 ? "" : mods.getValue();
      final String query = search.getText();
      final long revision = searchRevision.incrementAndGet();
      final var previous = pending.getAndSet(null);
      if (previous != null) previous.cancel(true);
      if (query.isBlank() && mod.isEmpty()) {
        catalog.entries(all, exactId.get());
        catalog.setDisable(false);
        return;
      }
      final java.util.function.Supplier<List<RegistryEntry>> matches = () -> resourceSearch.search(kind, query, mod)
          .stream().filter(entry -> renderableIngredient(result, entry)).toList();
      if (all.size() < 1000) {
        catalog.entries(matches.get(), exactId.get());
      } else pending.set(searchWorker.submit(() -> {
        final var filtered = matches.get();
        javafx.application.Platform.runLater(() -> {
          if (revision == searchRevision.get()) {
            catalog.entries(filtered, exactId.get());
            catalog.setDisable(false);
          }
        });
      }));
    };
    searchDelay.setOnFinished(event -> filter.run());
    addEventHandler(DialogEvent.DIALOG_HIDDEN, event -> {
      searchDelay.stop();
      searchRevision.incrementAndGet();
      searchWorker.shutdownNow();
    });
    final Runnable refreshChoices = () -> choices.getItems().setAll(selection.choices());
    final java.util.function.Supplier<String> existing = () -> Objects.toString(choices.getSelectionModel().getSelectedItem(), "");
    final java.util.function.Supplier<String> identityIssue = () -> {
      final var original = pickerContent(existing.get());
      if ((!original.nbt().isEmpty() || !original.components().isEmpty()) &&
          (!Objects.equals(original.id(), state.location()) ||
              (original.kind() == RecipeSlotContent.Kind.TAG) != state.tagMode()))
        return "This ingredient has stack data. Changing its identity requires an explicit Raw JSON edit.";
      return state.issue();
    };
    final java.util.function.Supplier<String> current = () -> {
      final String issue = identityIssue.get();
      if (!issue.isEmpty()) throw new IllegalArgumentException(issue);
      final var original = pickerContent(existing.get());
      if (Objects.equals(original.id(), state.location()) &&
          (original.kind() == RecipeSlotContent.Kind.TAG) == state.tagMode()) return existing.get();
      if (!state.tagMode() && kind == ResourceKind.FLUID) return "{\"fluid\":\"" + state.location() + "\"}";
      if (!state.tagMode() && kind == ResourceKind.CHEMICAL) return "{\"chemical\":\"" + state.location() + "\"}";
      return new RecipeFormService().ingredient(state.location(), state.tagMode());
    };
    final Runnable preview = () -> {
      variants.getChildren().clear();
      details.getChildren().clear();
      try {
        final var selectedIngredient = pickerContent(Objects.toString(choices.getSelectionModel().getSelectedItem(), ""));
        if (id.getText().isBlank() && selectedIngredient.kind() == RecipeSlotContent.Kind.DIFFERENCE) {
          details.getChildren().add(new Label("Current ingredient · NeoForge difference"));
          variants.getChildren().add(new RecipeSlotView(selectedIngredient, result, textures, 40, language, kind));
          return;
        }
        final var location = ResourceLocation.parse(id.getText());
        if (tag.isSelected()) {
          details.getChildren().add(new Label("#" + location));
          final var content = RecipeSlotContent.parse(new RecipeFormService().ingredient(location, true));
          final var indexed = new RecipeIngredientPreviewResolver().resolve(content, result, kind);
          variants.getChildren().add(new Label(indexed.resolved()
              ? "Accepted indexed members: " + indexed.candidates().size() : "Tag missing from this index"));
          variants.getChildren().add(new RecipeSlotView(content, result, textures, 40, language, kind));
          final var members = new Label(indexed.candidates().stream().limit(16)
              .map(candidate -> candidate.entry().id().toString()).collect(java.util.stream.Collectors.joining("\n")));
          if (indexed.candidates().size() > 16) members.setText(members.getText() + "\n…");
          variants.getChildren().add(members);
        } else {
          final var variant = pickerContent(Objects.toString(choices.getSelectionModel().getSelectedItem(), ""));
          result.registry().find(location).stream().filter(entry -> entry.kind() == kind).findFirst().ifPresent(entry -> {
            final String nbt = entry.id().equals(variant.id()) ? variant.nbt() : "";
            final var picture = new ResourcePreview(entry, result, textures, 36, () -> details.getScene() != null, value -> {
            }, nbt, entry.id().equals(variant.id()) ? variant.components() : "", true);
            final var name = new Label(resourceNames.displayName(entry, language));
            picture.localize(name, language, "");
            final var description = new Label(entry.id() + " · " + resourceNames.source(entry));
            description.setTooltip(new Tooltip(resourceNames.tooltip(entry, language) + (nbt.isBlank() ? "" : "\n" + nbt)));
            details.getChildren().addAll(picture, new VBox(3, name, description));
          });
        }
      } catch (IllegalArgumentException invalid) {
        variants.getChildren().add(new Label("Select a valid item or tag ID"));
      }
    };
    final Runnable validate = () -> {
      String issue = identityIssue.get();
      if (issue.isEmpty()) {
        final int active = choices.getSelectionModel().getSelectedIndex();
        final var alternatives = selection.choices();
        for (int index = 0; index < alternatives.size(); index++) {
          if (index == active) continue;
          final var choice = pickerContent(alternatives.get(index));
          if (choice.kind() == RecipeSlotContent.Kind.TAG && (!allowTag || !state.validTag(choice.id()))) {
            issue = "Alternative " + (index + 1) + " has an unavailable tag: " + choice.id();
            break;
          }
          if ((choice.kind() == RecipeSlotContent.Kind.ITEM || choice.kind() == RecipeSlotContent.Kind.FLUID)
              && !state.registered(choice.id())) {
            issue = "Alternative " + (index + 1) + " is absent from the resource index: " + choice.id();
            break;
          }
        }
      }
      validation.setText(issue.isEmpty() && allowAmount && !validAmount(amount.getEditor().getText(), amountLimit)
          ? "Amount must be 1.." + amountLimit : issue);
    };
    final boolean runtimeTags = result.recipes().tagIndex().hasRuntimeEvidence();
    final var globalChoices = new java.util.ArrayList<ResourceLocation>();
    final Runnable sync = () -> {
      loading[0] = true;
      try {
        exactId.set(Objects.toString(state.item(), ""));
        id.setText(Objects.toString(state.location(), ""));
        final var modes = tagOnly ? List.of("Tag") : state.canSelectTag() ? List.of(exactMode, "Tag") : List.of(exactMode);
        if (!mode.getItems().equals(modes)) mode.getItems().setAll(modes);
        mode.setValue(state.tagMode() ? "Tag" : exactMode);
        globalTags.setSelected(state.global());
        if (state.global() && globalChoices.isEmpty())
          result.recipes().tagIndex().definitions().stream().filter(value -> value.kind() == kind).map(TagDefinition::id)
              .distinct().filter(state::validTag).sorted().forEach(globalChoices::add);
        final var available = state.global() ? globalChoices : state.matching();
        if (!tags.getItems().equals(available)) tags.getItems().setAll(available);
        tags.setValue(state.tag());
        tags.setVisible(state.tagMode());
        tags.setManaged(state.tagMode());
        final String note = state.item() == null || state.global() ? "" : state.matching().isEmpty()
            ? (runtimeTags ? "This resource does not belong to any available tags." : "No compatible tags in the static index. Runtime membership is unknown.")
            : "Available tags: " + state.matching().size();
        membership.setText(note);
        membership.setVisible(!note.isEmpty());
        membership.setManaged(!note.isEmpty());
        mode.setTooltip(note.isEmpty() ? null : new Tooltip(note));
      } finally {
        loading[0] = false;
      }
      preview.run();
      validate.run();
    };
    mode.valueProperty().addListener((o, a, b) -> {
      if (loading[0] || b == null) return;
      changed[0] = true;
      state.tagMode(b.equals("Tag"));
      logger.debug("Ingredient mode changed: kind={}, item={}, tag={}, mode={}", kind, state.item(), state.tag(), b);
      sync.run();
    });
    tags.valueProperty().addListener((o, a, b) -> {
      if (loading[0] || b == null) return;
      changed[0] = true;
      state.selectTag(b);
      logger.debug("Ingredient tag selected: kind={}, item={}, tag={}, issue={}", kind, state.item(), state.tag(), state.issue());
      sync.run();
    });
    globalTags.selectedProperty().addListener((o, a, b) -> {
      if (loading[0]) return;
      changed[0] = true;
      state.global(b);
      sync.run();
    });
    picked.addListener((o, a, b) -> {
      if (b == null || tagOnly) return;
      changed[0] = true;
      state.selectItem(b);
      sync.run();
    });
    amount.getEditor().textProperty().addListener((o, a, b) -> { if (!loading[0]) validate.run(); });
    choices.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      if (b == null) return;
      loading[0] = true;
      try {
        final var content = pickerContent(b);
        state.load(content);
        if (tagOnly) {
          state.global(true);
          state.selectTag(content.id());
        }
        if (allowAmount && content.amount() > 0) {
          if (content.amount() <= amountLimit) amount.getValueFactory().setValue((int) content.amount());
          else amount.getEditor().setText(Long.toString(content.amount()));
        }
        changed[0] = false;
      } finally {
        loading[0] = false;
      }
      sync.run();
    });
    addChoice.setOnAction(event -> {
      try {
        selection.add(current.get());
        refreshChoices.run();
        choices.getSelectionModel().selectLast();
        changed[0] = false;
        error.setText("");
      } catch (RuntimeException invalid) {
        error.setText(invalid.getMessage());
      }
    });
    applyChoice.setOnAction(event -> {
      try {
        final int index = choices.getSelectionModel().getSelectedIndex();
        selection.replace(index, current.get());
        refreshChoices.run();
        choices.getSelectionModel().select(Math.max(0, index));
        changed[0] = false;
        error.setText("");
      } catch (RuntimeException invalid) {
        error.setText(invalid.getMessage());
      }
    });
    removeChoice.setOnAction(event -> {
      final int index = choices.getSelectionModel().getSelectedIndex();
      if (index >= 0) {
        selection.remove(index);
        refreshChoices.run();
        choices.getSelectionModel().selectFirst();
        if (choices.getItems().isEmpty()) {
          state.load(RecipeSlotContent.parse(""));
          sync.run();
        }
        changed[0] = false;
      }
    });
    if (!choices.getItems().isEmpty()) choices.getSelectionModel().selectFirst();
    else sync.run();
    if (!tag.isSelected() && !id.getText().isBlank()) search.setText(ResourceLocation.parse(id.getText()).path());
    final Runnable refreshSearch = () -> {
      if (all.size() < 1000) filter.run();
      else {
        searchRevision.incrementAndGet();
        catalog.setDisable(true);
        searchDelay.playFromStart();
      }
    };
    search.textProperty().addListener((o, a, b) -> refreshSearch.run());
    mods.valueProperty().addListener((o, a, b) -> refreshSearch.run());
    filter.run();
    final var ok = getDialogPane().lookupButton(ButtonType.OK);
    ok.getStyleClass().add("ingredient-picker-confirm");
    addEventHandler(DialogEvent.DIALOG_SHOWN, event -> javafx.application.Platform.runLater(() -> {
      search.requestFocus();
      search.selectAll();
    }));
    getDialogPane().addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
      if (event.getCode() == javafx.scene.input.KeyCode.F && event.isControlDown()) {
        search.requestFocus();
        search.selectAll();
        event.consume();
      } else if (event.getCode() == javafx.scene.input.KeyCode.ENTER
          && (event.getTarget() == search || event.getTarget() == catalog)) {
        if (catalog.selectedInResults(exactId.get()) && !ok.isDisabled()
            && !catalog.isDisabled()) ((Button) ok).fire();
        event.consume();
      }
    });
    ok.disableProperty().bind(validation.textProperty().isNotEmpty());
    getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
      try {
        validate.run();
        if (!validation.getText().isEmpty()) throw new IllegalArgumentException(validation.getText());
        if (chanceControls != null) chanceControls.edited();
        final String selected = current.get();
        if (allowAmount && !validAmount(amount.getEditor().getText(), amountLimit))
          throw new IllegalArgumentException("Amount must be 1.." + amountLimit);
        if (allowAmount) amount.getValueFactory().setValue(Integer.parseInt(amount.getEditor().getText()));
        if (range.isSelected()) selectedRange(amount.getValue(), maximum.getText());
        if (!componentJson.getText().isBlank()) {
          if (range.isSelected()) throw new IllegalArgumentException("Use either a quantity range or a simple component predicate");
          new GregTechComponentMatch(componentJson.getText(), strictComponents.isSelected());
        }
        if (changed[0] || selection.choices().isEmpty())
          selection.replace(choices.getSelectionModel().getSelectedIndex(), selected);
        selection.json();
      } catch (RuntimeException invalid) {
        error.setText(invalid.getMessage());
        event.consume();
      }
    });
    setResultConverter(button -> {
      if (button != ButtonType.OK) return null;
      final var content = pickerContent(selection.json());
      return new Selection(content.id(), content.kind() == RecipeSlotContent.Kind.TAG, amount.getValue(), selection.json(),
          chanceControls == null ? null : chanceControls.edited(),
          range.isSelected() ? selectedRange(amount.getValue(), maximum.getText()) : null,
          componentJson.getText().isBlank() ? null : new GregTechComponentMatch(componentJson.getText(), strictComponents.isSelected()),
          perTick.isSelected());
    });
  }

  private GregTechAmountRange selectedRange(final int minimum, final String maximum) {
    if (!validAmount(maximum)) throw new IllegalArgumentException("Maximum amount must be 1..1000000");
    return new GregTechAmountRange(minimum, Integer.parseInt(maximum));
  }

  private Button resourceTile(final RegistryEntry entry, final DiscoveryResult result, final TextureResourceService textures,
                              final ResourceBrowserViewModel names, final String language, final javafx.beans.property.StringProperty id, final CheckBox tag,
                              final ListView<String> choices, final boolean named) {
    final var tile = new Button();
    tile.setFocusTraversable(false);
    tile.setUserData(entry.id());
    tile.getStyleClass().add("ingredient-picker-entry");
    final int width = named ? 66 : 46, height = named ? 63 : 46;
    tile.setMinSize(width, height);
    tile.setPrefSize(width, height);
    tile.setMaxSize(width, height);
    final String title = names.displayName(entry, language);
    tile.setAccessibleText(title);
    tile.setTooltip(new Tooltip(names.tooltip(entry, language)));
    final var selected = javafx.css.PseudoClass.getPseudoClass("selected");
    final javafx.beans.InvalidationListener selection = observable -> tile.pseudoClassStateChanged(selected,
        entry.id().toString().equals(id.get()));
    final var weak = new javafx.beans.WeakInvalidationListener(selection);
    id.addListener(weak);
    tag.selectedProperty().addListener(weak);
    tile.getProperties().put("picker-selection", selection);
    selection.invalidated(id);
    final var variant = pickerContent(Objects.toString(choices.getSelectionModel().getSelectedItem(), ""));
    final var preview = new ResourcePreview(entry, result, textures, 36, () -> tile.getScene() != null, value -> {
    },
        entry.id().equals(variant.id()) && !tag.isSelected() ? variant.nbt() : "");
    if (named) {
      final var name = new Label(title);
      name.setMaxWidth(width - 6);
      final var content = new VBox(2, preview, name);
      content.setAlignment(javafx.geometry.Pos.CENTER);
      preview.localize(name, language, "");
      tile.setGraphic(content);
    } else tile.setGraphic(preview);
    tile.setOnMouseClicked(event -> {
      if (event.getButton() == javafx.scene.input.MouseButton.PRIMARY && event.getClickCount() == 2) {
        tile.fire();
        final var confirm = (Button) getDialogPane().lookupButton(ButtonType.OK);
        if (!confirm.isDisabled()) confirm.fire();
        event.consume();
      }
    });
    return tile;
  }

  private static final class ChanceControls extends VBox {
    private final GregTechSlotChance initial;
    private final ComboBox<GregTechSlotChance.Mode> mode = new ComboBox<>();
    private final TextField percent;
    private final TextField boost;

    private ChanceControls(final GregTechSlotChance initial, final boolean boostAvailable) {
      super(6);
      this.initial = initial;
      percent = new TextField(initial.mode() == GregTechSlotChance.Mode.CHANCED ? initial.percent() : "25");
      boost = new TextField(Integer.toString(initial.boost()));
      percent.setId("gt-slot-chance");
      boost.setId("gt-slot-chance-boost");
      mode.setId("gt-slot-chance-mode");
      mode.getItems().addAll(GregTechSlotChance.Mode.ALWAYS, GregTechSlotChance.Mode.CHANCED);
      if (initial.input()) mode.getItems().add(GregTechSlotChance.Mode.NON_CONSUMABLE);
      mode.setConverter(new javafx.util.StringConverter<>() {
        @Override
        public String toString(final GregTechSlotChance.Mode value) {
          if (value == null) return "";
          return switch (value) {
            case ALWAYS -> initial.input() ? "Always consumed" : "Guaranteed output";
            case CHANCED -> initial.input() ? "Chance-based consumption" : "Chance-based output";
            case NON_CONSUMABLE -> "Non-consumable";
          };
        }

        @Override
        public GregTechSlotChance.Mode fromString(final String value) {
          return mode.getValue();
        }
      });
      mode.setValue(initial.mode());
      final var fields = new HBox(8, new VBox(4, new Label(initial.input() ? "Consumption chance (%)" : "Output chance (%)"), percent));
      if (boostAvailable) fields.getChildren().add(new VBox(4, new Label("Chance boost"), boost));
      fields.visibleProperty().bind(mode.valueProperty().isEqualTo(GregTechSlotChance.Mode.CHANCED));
      fields.managedProperty().bind(fields.visibleProperty());
      getChildren().addAll(new HBox(8, new Label(initial.input() ? "Consumption mode" : "Output chance"), mode), fields);
    }

    private GregTechSlotChance edited() {
      if (mode.getValue() == initial.mode() && (mode.getValue() != GregTechSlotChance.Mode.CHANCED
          || initial.percent().equals(percent.getText()) && Integer.toString(initial.boost()).equals(boost.getText())))
        return null;
      final int newBoost = mode.getValue() == GregTechSlotChance.Mode.CHANCED ? Integer.parseInt(boost.getText().strip()) : 0;
      return initial.change(mode.getValue(), percent.getText(), newBoost);
    }
  }

  private RecipeSlotContent pickerContent(final String value) {
    final var content = RecipeSlotContent.parse(value);
    if (content.kind() != RecipeSlotContent.Kind.UNKNOWN) return content;
    try {
      final var node = new ResourceJsonReader().read(value);
      if (node instanceof com.fasterxml.jackson.databind.node.ObjectNode object && object.has("components")) {
        object.remove("components");
        return RecipeSlotContent.parse(object.toString());
      }
    } catch (java.io.IOException ignored) {
    }
    return content;
  }

  private boolean validAmount(final String text) {
    return validAmount(text, 1_000_000);
  }

  private boolean validAmount(final String text, final int limit) {
    try {
      final int value = Integer.parseInt(text);
      return value >= 1 && value <= limit;
    } catch (NumberFormatException invalid) {
      return false;
    }
  }

  private boolean renderableIngredient(final DiscoveryResult result, final RegistryEntry entry) {
    return !dev.recipeeditor.ui.rendering.InventoryPreviewProvider.shared().nonRenderableItem(result.registry(), entry.id());
  }
}
