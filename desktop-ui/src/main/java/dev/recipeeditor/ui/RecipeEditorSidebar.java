package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.*;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.IngredientDefinition;
import dev.recipeeditor.integrations.StorageCellDisassemblySchema;
import dev.recipeeditor.integrations.ModdedRecipeSchema;
import dev.recipeeditor.integrations.AdditionalRecipeSchema;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;

import java.util.*;

final class RecipeEditorSidebar extends BorderPane implements AutoCloseable {
  private final RecipeEditorService editor;
  private final dev.recipeeditor.recipeengine.editor.DynamicRecipeSource dynamicSource =
      new dev.recipeeditor.recipeengine.editor.DynamicRecipeSource();
  private java.util.function.BiFunction<String, String, java.util.concurrent.CompletableFuture<String>> dynamicValidation;
  private java.util.function.BooleanSupplier dynamicValidationAvailable = () -> false;
  private ProjectSlotRoles projectSlotRoles;
  private String runtimeType = "";

  void projectSlotRoles(final ProjectSlotRoles roles) {
    projectSlotRoles = roles;
  }

  private dev.recipeeditor.recipeengine.RecipeIndex snapshotRecipes;

  void runtimeType(final String type, final dev.recipeeditor.recipeengine.RecipeIndex recipes) {
    snapshotRecipes = recipes;
    runtimeType = type;
  }
  private RecipeViewerRoles viewerRoles = RecipeViewerRoles.EMPTY;

  void viewerRoles(final RecipeViewerRoles roles) {
    viewerRoles = roles;
  }
  private boolean checkingInferredSlot;

  void dynamicValidation(final java.util.function.BiFunction<String, String, java.util.concurrent.CompletableFuture<String>> validation,
                         final java.util.function.BooleanSupplier available) {
    dynamicValidation = validation;
    dynamicValidationAvailable = available;
  }
  private final dev.recipeeditor.integrations.api.IntegrationContext integration;
  private final RecipeEditorProvider modEditor = new GregTechRecipeEditorProvider();
  private final DiscoveryResult discovery;
  private final EditorTasks tasks;
  private final RecipeEditSession session;
  private final RecipeLayoutResolver layoutResolver = new RecipeLayoutResolver();
  private final RecipeFormService forms;
  private final VanillaRecipeConversion conversion;
  private final boolean componentStack;
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(RecipeEditorSidebar.class);
  private final TextureResourceService textures = new TextureResourceService();
  private final TextArea raw = new TextArea(), diff = new TextArea();
  private final VBox visual = new VBox(12), advanced = new VBox(10);
  private final Label state = new Label(), issues = new Label();
  private final Label identity = new Label();
  private final NotificationBanner notifications = new NotificationBanner();
  private final Button saveButton = new Button("Save recipe");
  private final Button savePendingButton = new Button("Save draft without export");
  private final FlowPane actions = new FlowPane(8, 6);
  private final java.util.Map<String, GregTechResearch.Link> researchDrafts = new java.util.HashMap<>();
  private final PauseTransition debounce = new PauseTransition(Duration.millis(300));
  private final boolean creating;
  private RecipeEditPreview preview;
  private final Map<String, String> pendingAdvanced = new LinkedHashMap<>();
  private final Set<String> machineProperties = new LinkedHashSet<>();
  private boolean alive = true, saving;
  private final Deque<String> draftUndo = new ArrayDeque<>(), draftRedo = new ArrayDeque<>();
  private boolean restoringDraft;
  private double slotSize = 64;
  private List<GregTechMachineCatalog.Machine> machines = List.of();
  private WorldRegistryIndex worldRegistry = WorldRegistryIndex.empty();

  void worldRegistry(final WorldRegistryIndex value) {
    worldRegistry = value;
  }
  private final TextField migrationId = new TextField();
  private long validationSequence;
  private boolean migrationSaved;
  private final java.util.prefs.Preferences preferences = java.util.prefs.Preferences.userNodeForPackage(RecipeEditorSidebar.class);
  private boolean durationSeconds = preferences.getBoolean("gregTechDurationSeconds", false);
  private Runnable saved = () -> {
  };
  private Runnable cancelled = () -> {
  };
  private String language = Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us";

  RecipeEditorSidebar(final DiscoveryResult discovery, final RecipeEditorService editor, final EditorTasks tasks, final RecipeEditSession session, final boolean creating, final dev.recipeeditor.integrations.api.IntegrationContext integration) {
    final var schema = new dev.recipeeditor.integrations.MinecraftCompatibilityRegistry().find(integration.minecraftVersion())
        .map(dev.recipeeditor.integrations.RecipeFormatAdapter::vanillaSchema).orElse(VanillaStackFormat.LEGACY_STACK);
    forms = new RecipeFormService(schema);
    conversion = new VanillaRecipeConversion(schema);
    componentStack = schema.componentStack();
    this.integration = integration;
    this.discovery = discovery;
    this.editor = editor;
    this.tasks = tasks;
    this.session = session;
    this.creating = creating;
    getStyleClass().add("workspace-view");
    setMinWidth(280);
    migrationId.setPromptText("Explicit target recipe ID");
    migrationId.textProperty().addListener((o, a, b) -> {
      saveButton.setDisable(true);
      debounce.playFromStart();
    });
    raw.setTextFormatter(new TextFormatter<String>(change -> {
      if (change.getControlNewText().length() > 2 * 1024 * 1024) {
        issues.setText("Editor limit: 2 MiB characters; input rejected");
        return null;
      }
      return change;
    }));
    raw.setId("recipe-raw-json");
    raw.setText(session.rawJson());
    diff.setEditable(false);
    diff.setWrapText(true);
    raw.setWrapText(true);
    visual.setPadding(new Insets(8));
    advanced.setPadding(new Insets(12));
    final var format = new Button("Format JSON");
    format.setOnAction(e -> patch(text -> forms.format(text)));
    final var apply = new Button("Validate / Apply JSON");
    apply.setOnAction(e -> validateDraft());
    final var rawPane = new BorderPane(raw);
    rawPane.setTop(new HBox(10, format, apply, new Label("Unknown types: syntax/ID checks only; no semantic adapter.")));
    final var advancedPane = fold("Advanced properties", advanced);
    if (dynamicSource.isDraft(session.source())) {
      advancedPane.visibleProperty().bind(javafx.beans.binding.Bindings.isNotEmpty(advanced.getChildren()));
      advancedPane.managedProperty().bind(advancedPane.visibleProperty());
    }
    final var editorContent = new VBox(8, visual, advancedPane,
        fold("Draft JSON", rawPane), fold("Draft diff", diff));
    final var visualScroll = new ScrollPane(editorContent);
    visualScroll.setFitToWidth(true);
    issues.setWrapText(true);
    issues.setMaxWidth(950);
    issues.getStyleClass().add("validation-error");
    final var warnings = new ScrollPane(issues);
    warnings.setFitToWidth(true);
    warnings.setPrefViewportHeight(72);
    final var diagnostics = fold("Draft validation", warnings);
    diagnostics.visibleProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
        () -> !issues.getText().isBlank(), issues.textProperty()));
    diagnostics.managedProperty().bind(diagnostics.visibleProperty());
    final var undoDraft = new Button("Undo draft");
    undoDraft.setOnAction(event -> restoreDraft(draftUndo, draftRedo));
    final var redoDraft = new Button("Redo draft");
    redoDraft.setOnAction(event -> restoreDraft(draftRedo, draftUndo));
    final var resetDraft = new Button("Cancel changes");
    resetDraft.setOnAction(event -> {
      if (saving) return;
      pendingAdvanced.clear();
      session.cancel();
      raw.setText(session.rawJson());
      logger.debug("Recipe changes discarded: {}", session.id());
      cancelled.run();
      if (alive) validateDraft();
    });
    saveButton.setOnAction(event -> save());
    actions.getChildren().addAll(saveButton, resetDraft, undoDraft, redoDraft);
    if (dynamicSource.isPending(session.source())) {
      savePendingButton.disableProperty().bind(saveButton.disableProperty());
      savePendingButton.setOnAction(event -> save(saved, false));
      actions.getChildren().add(1, savePendingButton);
    }
    identity.setWrapText(true);
    identity.setText("Recipe ID: " + session.id());
    final var header = new VBox(8, identity, notifications, state);
    if (RecipeLoadConditions.present(session.originalJson())) {
      final var conditions = new Label("Original loader conditions apply. JSON export preserves them.");
      conditions.setWrapText(true);
      header.getChildren().add(conditions);
    }
    header.getStyleClass().add("view-header");
    setTop(header);
    setCenter(visualScroll);
    setBottom(new VBox(6, diagnostics, actions));
    raw.textProperty().addListener((o, a, b) -> {
      notifications.dismiss();
      if (!restoringDraft && !a.equals(b)) {
        draftUndo.addFirst(a);
        while (draftUndo.size() > 16) draftUndo.removeLast();
        draftRedo.clear();
      }
      try {
        session.setRawJson(b);
        preview = null;
        visual.getChildren().setAll(new Label("Raw JSON changed. Visual state is unavailable until validation completes."));
        advanced.getChildren().clear();
        saveButton.setDisable(true);
        state.setText("Unsaved editor changes");
        debounce.playFromStart();
      } catch (RuntimeException error) {
        issues.setText(error.getMessage());
        saveButton.setDisable(true);
      }
    });
    debounce.setOnFinished(e -> validateDraft());
    validateDraft();
  }

  boolean allowClose() {
    return !saving && (!(session.dirty() || !pendingAdvanced.isEmpty()) || confirmDiscard());
  }

  boolean hasPendingChanges() {
    return saving || session.dirty() || !pendingAdvanced.isEmpty();
  }

  boolean canSaveForExport() {
    return !saveButton.isDisabled();
  }

  void saveForExport(final Runnable continuation) {
    save(continuation);
  }

  void leaveFor(final Runnable continuation) {
    if (saving) return;
    if (!session.dirty() && pendingAdvanced.isEmpty()) {
      continuation.run();
      return;
    }
    final var save = new ButtonType("Save", ButtonBar.ButtonData.YES);
    final var discard = new ButtonType("Discard", ButtonBar.ButtonData.NO);
    final var alert = new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION, "Save changes to this recipe before leaving?", save, discard, ButtonType.CANCEL));
    alert.initOwner(getScene().getWindow());
    alert.getDialogPane().lookupButton(save).setDisable(saveButton.isDisabled() || !pendingAdvanced.isEmpty());
    final var selected = alert.showAndWait().orElse(ButtonType.CANCEL);
    if (selected == discard) continuation.run();
    else if (selected == save) save(continuation);
  }

  void language(final String value) {
    language = Objects.requireNonNull(value);
    if (preview != null) render(preview);
  }

  @Override
  public void close() {
    alive = false;
    debounce.stop();
    textures.close();
  }

  void action(final Node button) {
    actions.getChildren().add(button);
  }

  void afterSave(final Runnable action) {
    saved = action;
  }

  void afterCancel(final Runnable action) {
    cancelled = action;
  }

  void machines(final List<GregTechMachineCatalog.Machine> values) {
    machines = List.copyOf(values);
    validateDraft();
  }

  void sourceMod(final String value) {
    identity.setText("Recipe ID: " + session.id() + " · Source mod: " + value);
  }

  private TitledPane fold(final String name, final Node content) {
    final var pane = new TitledPane(name, content);
    pane.setExpanded(false);
    return pane;
  }

  private boolean confirmDiscard() {
    final var alert = new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION, "Discard unsaved editor changes? Project changes already saved by this dialog remain in memory.", ButtonType.YES, ButtonType.NO));
    alert.initOwner(getScene().getWindow());
    return alert.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
  }

  private void validateDraft() {
    final String text = raw.getText(), target = migrationId.getText();
    final long revision = session.revision(), check = ++validationSequence;
    final var catalog = machines;
    saveButton.setDisable(true);
    tasks.submit(() -> {
      final var value = new RecipeDraftPreviewService().inspect(editor.validator(), session.id(), session.source(), session.originalJson(), text);
      return new Checked(value, checkMigration(text, target, catalog));
    }, checked -> {
      if (!alive || revision != session.revision() || check != validationSequence) return;
      final var value = checked.preview();
      preview = value;
      issues.setText((new RecipeValidationPresenter().format(value) + "\n" + String.join("\n", checked.migration().issues())).strip());
      saveButton.setDisable(saving || migrationSaved || !creating && !session.dirty() && !savedPending() || !canAuthor(value.validation().recipe()) || !value.validation().valid()
          || !pendingAdvanced.isEmpty() || !checked.migration().issues().isEmpty());
      raw.setEditable(!migrationSaved && canAuthor(value.validation().recipe())
          && !value.type().equals("gtceu:crafting_shaped_strict"));
      state.setText(!pendingAdvanced.isEmpty() ? "Unapplied Advanced fields: " + pendingAdvanced.keySet() + ". Apply them or Reset draft before Save." : session.dirty() ? "Unsaved editor changes" : "Draft matches last Apply/Save · project file may still need Save Project");
      render(value);
      diff.setText(value.diffError().isEmpty() ? value.differences().stream().map(d -> d.path() + "\n- " + d.before() + "\n+ " + d.after()).collect(java.util.stream.Collectors.joining("\n\n")) : value.diffError());
    }, error -> {
      if (alive && revision == session.revision()) issues.setText(error.getMessage());
    });
  }

  private record Migration(ResourceLocation target, List<String> issues) {
  }

  private record Checked(RecipeEditPreview preview, Migration migration) {
  }

  private Migration checkMigration(final String text, final String targetText,
                                   final List<GregTechMachineCatalog.Machine> catalog) {
    try {
      final String original = forms.type(session.originalJson()), changed = forms.type(text);
      final var machine = catalog.stream().filter(row -> row.id().toString().equals(changed)).findFirst();
      final var capacityIssues = machine.map(row -> new GregTechMachineSlots().violations(row,
          new GregTechRecipeMapper().object(text))).orElse(List.of());
      if ("7.1.4".equals(integration.mods().get("gtceu")) && original.equals(changed) && changed.startsWith("gtceu:") && (creating ||
          editor.authoringBases().findById(session.id()).stream().anyMatch(base -> new RuntimeRecipeBase().matches(base.source())))) {
        final var issues = new ArrayList<>(capacityIssues);
        issues.addAll(new GregTechRecipeExporter().unsupported(new GregTechRecipeMapper().map(session.id(), text, false)));
        return new Migration(session.id(), issues);
      }
      if (original.equals(changed) || (!original.startsWith("gtceu:") && catalog.stream().noneMatch(m -> m.id().toString().equals(original))))
        return new Migration(session.id(), capacityIssues);
      if (machine.isEmpty())
        return new Migration(session.id(), List.of("The target machine is not confirmed in the runtime snapshot."));
      final var target = ResourceLocation.parse(targetText.strip());
      final var result = new RecipeTypeMigrationService().preview(text, target, machine.orElseThrow(), integration);
      final var problems = new ArrayList<>(result.issues());
      problems.addAll(capacityIssues);
      if (target.equals(session.id())) problems.add("The target KubeJS builder requires an explicit new recipe ID.");
      return new Migration(target, problems);
    } catch (RuntimeException failure) {
      return new Migration(session.id(), List.of(Objects.toString(failure.getMessage(), "Invalid machine migration or target ID")));
    }
  }

  private void render(final RecipeEditPreview value) {
    getCenter().setStyle("");
    visual.setPadding(new Insets(8));
    visual.getChildren().clear();
    advanced.getChildren().clear();
    if (value.validation().recipe() == null) {
      visual.getChildren().add(new Label("Repair the recipe using Raw JSON; validation details are shown below."));
      return;
    }
    if (!canAuthor(value.validation().recipe())) {
      visual.getChildren().add(new Label("Read-only mod adapter: authoring/export require a separately verified implementation."));
      layoutResolver.resolve(value.validation().recipe()).ifPresent(model -> visual.getChildren().add(new RecipeLayoutRenderer(model, discovery, textures, slotSize, language, RecipeLayoutRenderer.Mode.VIEWER, null)));
      return;
    }
    if (!dynamicSource.isDraft(session.source()) && modEditor.supports(value.validation().recipe(), integration)) {
      final var selected = ResourceLocation.parse(value.type());
      final var selector = machineSelector(value.type(), machines, integration, this::convertMachine);
      if (!migrationSaved && selector != null) visual.getChildren().add(selector);
      else
        visual.getChildren().add(new Label("Changing machine requires a compatible target and captured slot limits."));
      final var target = machines.stream().filter(machine -> machine.id().equals(selected)).findFirst();
      final var draft = value.validation().recipe();
      final var presentation = new GregTechPresentation(target.map(GregTechMachineCatalog.Machine::metadata).orElse(Map.of()),
          integration.mods().getOrDefault("gtceu", "UNKNOWN"));
      new GregTechRecipeVisualization().project(draft.id(), draft.type().displayId(),
              com.google.gson.JsonParser.parseString(draft.rawJson()).getAsJsonObject(), draft.source(), presentation)
          .flatMap(layoutResolver::resolve)
          .ifPresent(layout -> {
            final var expanded = target.map(machine -> new GregTechMachineSlots().apply(layout, machine)).orElse(layout);
            final var drawing = new RecipeLayoutRenderer(expanded, discovery, textures, slotSize, language,
                RecipeLayoutRenderer.Mode.VIEWER, null);
            if (!migrationSaved)
              target.ifPresent(machine -> configureMachineSlots(drawing, machine, draft.rawJson(), this::editMachineSlot));
            visual.getChildren().add(drawing);
          });
      if (!forms.type(session.originalJson()).equals(value.type())) {
        if (migrationId.getParent() instanceof Pane pane) pane.getChildren().remove(migrationId);
        visual.getChildren().add(new VBox(5, new Label("Target ID · namespace:" + selected.path() + "/name"), migrationId));
      }
      visual.getChildren().add(machineProperties(draft));
      final var context = new RecipeEditorContext(draft, integration, discovery, language,
          this::changeCondition, target.map(GregTechMachineCatalog.Machine::metadata).orElse(Map.of()), worldRegistry);
      if (selected.toString().equals("gtceu:assembly_line")) {
        final var research = new java.util.ArrayList<>(new GregTechResearch().links(editor.effective()));
        research.removeIf(link -> researchDrafts.containsKey(link.key().id()));
        research.addAll(researchDrafts.values());
        advanced.getChildren().add(new GregTechRecipeEditorProvider().createEditor(context,
            new GregTechResearchEditor(context, research, textures, machines, link -> researchDrafts.put(link.key().id(), link))));
      } else advanced.getChildren().add(modEditor.createEditor(context));
      final var data = new GregTechRecipeMapper().object(draft.rawJson()).path("data");
      machineProperty(advanced, "Blast temperature (K)", "/data/ebf_temp", data.path("ebf_temp"));
      if (selected.namespace().equals("gtceu") && selected.path().equals("fusion_reactor"))
        machineProperty(advanced, "Fusion start energy (EU)", "/data/eu_to_start", data.path("eu_to_start"));
      return;
    }
    final var schema = dev.recipeeditor.integrations.ModdedRecipeSchema.editable(value.validation().recipe(), integration);
    if (schema.isPresent()) {
      renderModdedRecipe(value.validation().recipe(), schema.get());
      return;
    }
    if (dynamicSource.isDraft(session.source())) {
      final var dynamic = new DynamicRecipeEditor(snapshotRecipes, this::validateDynamicChange);
      if (savedPending())
        visual.getChildren().add(new Label("Saved project draft · not verified by the game serializer."));
      if (!dynamicValidationAvailable.getAsBoolean())
        visual.getChildren().add(new Label("Offline edits are saved as drafts not verified by the game serializer."));
      var form = componentStack && value.type().equals(dev.recipeeditor.integrations.MachineRecipeAdapter.CREATE_MIXING)
          ? dynamic.createMixing(value.validation().recipe(), discovery, textures, slotSize, language, this::patch)
          : dynamic.create(value.validation().recipe(), discovery, textures, slotSize, language, viewerRoles, creating,
              this::applyDynamicField, this::validateInferredSlot, projectSlotRoles, runtimeType, advanced);
      boolean astral = AstralRecipeView.supports(value.type()) && form.lookup("#astral-recipe") != null;
      if (astral) {
        getCenter().setStyle("-fx-padding: 0; -fx-background-insets: 0;");
        visual.setPadding(Insets.EMPTY);
      }
      if (astral && form instanceof VBox content) {
        var heading = content.lookup("#dynamic-editor-heading");
        var intro = AstralRecipeView.intro(visual);
        if (heading != null) {
          content.getChildren().remove(heading);
          intro.getChildren().addFirst(heading);
        }
        intro.minHeightProperty().bind(javafx.beans.binding.Bindings.max(Region.USE_COMPUTED_SIZE,
            javafx.beans.binding.Bindings.subtract(AstralRecipeView.INTRO_HEIGHT - visual.getSpacing(),
                ((Region) getTop()).heightProperty())));
      }
      visual.getChildren().add(form);
      return;
    }
    if (!value.visualSupported()) {
      visual.getChildren().add(new Label("Visual editing unavailable. Raw JSON is preserved; unknown recipes have limited semantic validation."));
      advanced.getChildren().add(new Label("No adapter for this type. Inspect and edit Raw JSON explicitly."));
      return;
    }
    final var selector = typeSelector(value.type(), language, integration, this::convertType);
    if (selector != null) visual.getChildren().add(selector);
    final var shared = layoutResolver.resolve(value.validation().recipe());
    if (shared.isPresent()) {
      final var actions = new RecipeLayoutRenderer.Actions(this::chooseInput, this::clearInput, this::chooseOutput);
      visual.setAlignment(javafx.geometry.Pos.TOP_CENTER);
      visual.getChildren().add(new RecipeLayoutRenderer(shared.get(), discovery, textures, slotSize, language, creating ? RecipeLayoutRenderer.Mode.CREATOR : RecipeLayoutRenderer.Mode.EDITOR, actions));
      final var scale = new Spinner<Integer>(40, 80, (int) slotSize, 8);
      scale.setPrefWidth(100);
      scale.setAccessibleText("Recipe slot size in pixels");
      scale.valueProperty().addListener((o, a, b) -> {
        slotSize = b;
        render(value);
      });
      final var sizing = new HBox(8, new Label("Slot size"), scale);
      sizing.setAlignment(javafx.geometry.Pos.CENTER);
      visual.getChildren().add(sizing);
      renderAdvancedFields(value);
      return;
    }
    visual.getChildren().add(new Label("No visual adapter for this recipe. Inspect Raw JSON."));
    renderAdvancedFields(value);
  }

  private void renderModdedRecipe(final RecipeDefinition recipe, final dev.recipeeditor.integrations.ModdedRecipeSchema schema) {
    layoutResolver.resolve(recipe).ifPresent(layout -> {
      final var view = new RecipeLayoutRenderer(layout, discovery, textures, slotSize, language,
          RecipeLayoutRenderer.Mode.VIEWER, null);
      configureSchemaSlots(view, schema, (group, index) -> chooseSchemaSlot(schema, group, index),
          (group, index) -> clearSchemaSlot(schema, group, index));
      visual.getChildren().add(view);
    });
    schema.additional().ifPresent(additional -> renderAdditionalProperties(recipe, additional));
    final var values = forms.fields(recipe.rawJson());
    if (!schema.modes().isEmpty()) {
      final var mode = new ComboBox<String>(javafx.collections.FXCollections.observableArrayList(
          schema.modes()));
      mode.setValue(new GregTechRecipeMapper().object(recipe.rawJson()).path("mode").asText());
      mode.setOnAction(event -> patch(text -> schema.replaceMode(text, mode.getValue())));
      visual.getChildren().add(new HBox(8, new Label("Processing mode"), mode));
    }
    for (final String property : schema.numericProperties()) {
      final var input = new TextField(values.get(property));
      final var apply = new Button("Apply");
      final String label = property.equals("cookingtime") ? "Cooking time (ticks)" : "Energy";
      input.setAccessibleText(label);
      final Runnable commit = () -> patch(text -> schema.replaceProperty(text, property, Integer.parseInt(input.getText().strip())));
      input.setOnAction(event -> commit.run());
      apply.setOnAction(event -> commit.run());
      advanced.getChildren().add(new HBox(8, new Label(label), input, apply));
    }
  }

  private void renderAdditionalProperties(final RecipeDefinition recipe, final AdditionalRecipeSchema schema) {
    final var root = schema.object(recipe.rawJson());
    for (final String key : schema.properties()) {
      final var label = new Label(key.replace('_', ' '));
      final var value = root.path(key);
      if (key.equals("category")) {
        final var category = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(AdditionalRecipeSchema.CATEGORIES));
        category.setValue(value.asText("misc"));
        category.setOnAction(event -> patch(text -> schema.replaceProperty(text, key, category.getValue())));
        visual.getChildren().add(new HBox(8, label, category));
      } else if (key.equals("is_rotated")) {
        final var rotated = new CheckBox("Rotate pattern");
        rotated.setSelected(value.asBoolean());
        rotated.setOnAction(event -> patch(text -> schema.replaceProperty(text, key, Boolean.toString(rotated.isSelected()))));
        visual.getChildren().add(rotated);
      } else if (key.equals("circumstance")) {
        final var conditions = new ComboBox<>(javafx.collections.FXCollections.observableArrayList("Water (default)", "Explosion", "Fluid tag"));
        conditions.setValue(switch (value.path("type").asText()) {
          case "explosion" -> "Explosion";
          case "fluid" -> "Fluid tag";
          default -> "Water (default)";
        });
        final var tag = new TextField(value.path("tag").asText());
        tag.setPromptText("Fluid tag ID");
        tag.disableProperty().bind(conditions.valueProperty().isNotEqualTo("Fluid tag"));
        final var apply = new Button("Apply");
        apply.setOnAction(event -> patch(text -> {
          final String setting = switch (conditions.getValue()) {
            case "Explosion" -> "{\"type\":\"explosion\"}";
            case "Fluid tag" -> "{\"type\":\"fluid\",\"tag\":\"" + ResourceLocation.parse(tag.getText().strip()) + "\"}";
            default -> "";
          };
          return schema.replaceProperty(text, key, setting);
        }));
        visual.getChildren().add(new HBox(8, label, conditions, tag, apply));
      } else {
        final var input = new TextField(value.isMissingNode() ? "" : value.asText(value.toString()));
        final var apply = new Button("Apply");
        final Runnable commit = () -> patch(text -> schema.replaceProperty(text, key, input.getText().strip()));
        input.setOnAction(event -> commit.run());
        apply.setOnAction(event -> commit.run());
        input.setAccessibleText(label.getText());
        visual.getChildren().add(new HBox(8, label, input, apply));
      }
    }
  }

  static void configureSchemaSlots(final RecipeLayoutRenderer view, final dev.recipeeditor.integrations.ModdedRecipeSchema schema,
      final java.util.function.BiConsumer<String, Integer> edit, final java.util.function.BiConsumer<String, Integer> clear) {
    view.machineSlots((slot, address) -> {
      if (schema.additional().isPresent()) {
        schema.additional().orElseThrow().field(address.group()).ifPresent(field -> {
          final boolean removable = field.value() == AdditionalRecipeSchema.Value.GRID
              || field.value() == AdditionalRecipeSchema.Value.INGREDIENTS;
          slot.editable(() -> edit.accept(address.group(), address.index()),
              removable && address.recipeIndex() >= 0 ? () -> clear.accept(address.group(), address.index()) : null);
        });
        return;
      }
      if (schema.craftingUnitTransform()) {
        slot.editable(() -> edit.accept(address.group(), address.index()), null);
        return;
      }
      if (schema.storageCellDisassembly()) {
        final boolean recoveredItem = address.group().equals(StorageCellDisassemblySchema.OUTPUTS);
        slot.editable(() -> edit.accept(address.group(), address.index()),
            recoveredItem && address.recipeIndex() >= 0 ? () -> clear.accept(address.group(), address.index()) : null);
        return;
      }
      if (schema.entropy() && dev.recipeeditor.integrations.EntropyRecipeSchema.Slot.forGroup(address.group()).isPresent()) {
        slot.editable(() -> edit.accept(address.group(), address.index()),
            address.recipeIndex() < 0 ? null : () -> clear.accept(address.group(), address.index()));
        return;
      }
      if (schema.inscriber() && dev.recipeeditor.integrations.ModdedRecipeSchema.INSCRIBER_SLOTS.contains(address.group())) {
        slot.editable(() -> edit.accept(address.group(), address.index()), () -> clear.accept(address.group(), address.index()));
        return;
      }
      if (address.group().equals("ingredients") || address.group().equals("ingredient") || address.group().equals("result"))
        slot.editable(() -> edit.accept(address.group(), address.index()), null);
    });
  }

  void clearSchemaSlot(final dev.recipeeditor.integrations.ModdedRecipeSchema schema, final String group, final int index) {
    if (schema.additional().isPresent()) {
      final var additional = schema.additional().orElseThrow();
      patch(text -> additional.replace(text, additional.field(group).orElseThrow(), index, "", null, 0));
      return;
    }
    if (schema.storageCellDisassembly()) {
      patch(text -> schema.replaceDisassemblySlot(text, group, index, null, 0));
      return;
    }
    patch(text -> schema.entropy() ? schema.replaceEntropySlot(text,
        dev.recipeeditor.integrations.EntropyRecipeSchema.Slot.forGroup(group).orElseThrow(), index, null, 0)
        : schema.replaceInscriberInput(text, group, null));
  }

  void chooseMixingSlot(final String group, final int index, final ResourceKind kind) {
    final var data = com.google.gson.JsonParser.parseString(raw.getText()).getAsJsonObject();
    new DynamicRecipeEditor().pickMixing(this, data, group, index, kind, discovery, language, this::patch);
  }

  void chooseSchemaSlot(final dev.recipeeditor.integrations.ModdedRecipeSchema schema, final String group, final int index) {
    final var json = new GregTechRecipeMapper().object(raw.getText());
    if (schema.additional().isPresent()) {
      final var additional = schema.additional().orElseThrow();
      final var field = additional.field(group).orElseThrow();
      final boolean exact = field.value() == AdditionalRecipeSchema.Value.EXACT;
      final boolean stack = field.value() == AdditionalRecipeSchema.Value.STACK;
      new IngredientPicker(getScene().getWindow(), discovery, ResourceKind.ITEM, !exact && !stack,
          stack, additional.value(json, field, index), language).showAndWait().ifPresent(choice ->
          patch(text -> additional.replace(text, field, index, choice.json(), choice.id(), choice.amount())));
      return;
    }
    if (schema.craftingUnitTransform()) {
      final boolean output = group.equals(ModdedRecipeSchema.UPGRADED_BLOCK);
      final var kind = output ? ResourceKind.BLOCK : ResourceKind.ITEM;
      final var current = json.path(group);
      final String initial = current.isMissingNode() ? "" : (output ? "{\"block\":" : "{\"item\":") + current + "}";
      new IngredientPicker(getScene().getWindow(), discovery, kind, false, false, initial, language)
          .showAndWait().ifPresent(choice -> patch(text -> schema.replaceCraftingUnitPart(text, group, choice.id())));
      return;
    }
    if (schema.storageCellDisassembly()) {
      final boolean output = group.equals(StorageCellDisassemblySchema.OUTPUTS);
      final var current = output ? json.path(group).path(index) : json.path(group);
      final String initial = current.isMissingNode() ? ""
          : output ? current.toString() : "{\"item\":" + current + "}";
      new IngredientPicker(getScene().getWindow(), discovery, ResourceKind.ITEM, false, output, initial, language)
          .showAndWait().ifPresent(choice -> patch(text -> schema.replaceDisassemblySlot(
              text, group, index, choice.id(), choice.amount())));
      return;
    }
    if (schema.entropy()) {
      chooseEntropySlot(schema, json, group, index);
      return;
    }
    final boolean output = group.equals("result");
    final var inputs = json.path(schema.inputField());
    final var initial = output ? json.path("result") : schema.inscriber() ? inputs.path(group) : schema.inputCount() == 1 ? inputs : inputs.path(index);
    final boolean editableChargerInput = schema.charger() && (initial.isMissingNode() || initial.isArray());
    if (!output && !editableChargerInput && !(schema.inscriber() && initial.isMissingNode()) && (!initial.isObject() || initial.size() != 1
        || !initial.path("item").isTextual() && !initial.path("tag").isTextual())) {
      issues.setText("Use Raw JSON to edit this specialized ingredient.");
      return;
    }
    final var kind = output && schema.fluidOutput() ? ResourceKind.FLUID : ResourceKind.ITEM;
    final String initialJson = initial.isMissingNode() || output && !initial.has(schema.resultId()) ? ""
        : output && !schema.fluidOutput() ? initial.toString()
        : output ? "{\"fluid\":\"" + initial.path(schema.resultId()).asText()
            + "\",\"amount\":" + initial.path(schema.resultAmount()).asInt(1) + "}" : initial.toString();
    new IngredientPicker(getScene().getWindow(), discovery, kind, !output, output && !schema.resultAmount().isEmpty(), initialJson, language)
        .showAndWait().ifPresent(selection -> patch(text -> output
            ? schema.replaceOutput(text, selection.id(), selection.amount())
            : schema.inscriber() ? schema.replaceInscriberInput(text, group, selection.json())
            : schema.replaceInput(text, index, selection.json())));
  }

  private void chooseEntropySlot(final dev.recipeeditor.integrations.ModdedRecipeSchema schema,
      final com.fasterxml.jackson.databind.JsonNode json, final String group, final int index) {
    final var slot = dev.recipeeditor.integrations.EntropyRecipeSchema.Slot.forGroup(group).orElseThrow();
    final var value = slot.value(json);
    final boolean drop = slot == dev.recipeeditor.integrations.EntropyRecipeSchema.Slot.DROPS;
    final String initial;
    if (drop) initial = value.has(index) ? value.get(index).toString() : "";
    else {
      final var id = value.path("id");
      initial = id.isTextual() ? "{\"" + slot.kind().name().toLowerCase(java.util.Locale.ROOT)
          + "\":" + id + "}" : "";
    }
    new IngredientPicker(getScene().getWindow(), discovery, slot.kind(), false, drop, initial, language)
        .showAndWait().ifPresent(choice -> patch(text -> schema.replaceEntropySlot(text, slot, index, choice.id(), choice.amount())));
  }

  private void renderAdvancedFields(final RecipeEditPreview value) {
    final var schema = new VanillaRecipeSchema().fields(value.type());
    final var fields = schema.stream().map(VanillaRecipeSchema.Field::key).collect(java.util.stream.Collectors.toSet());
    for (final var field : schema) {
      final var parent = new CookingRecipeLayoutProvider().find(value.type()).isPresent()
          && Set.of("cookingtime", "experience").contains(field.key()) ? visual : advanced;
      advancedField(parent, field, value.fields().getOrDefault(field.key(), field.defaultJson()));
    }
    advanced.getChildren().add(new Label("Other / unknown properties are preserved. Use Raw JSON for explicit changes:"));
    value.fields().forEach((name, json) -> {
      if (!fields.contains(name)) {
        final var label = new Label(name + ": " + brief(json));
        label.setWrapText(true);
        label.setMaxWidth(850);
        advanced.getChildren().add(label);
      }
    });
  }

  private void changeCondition(final int index, final com.fasterxml.jackson.databind.JsonNode value) {
    final String current = raw.getText();
    final long revision = session.revision();
    tasks.submit(() -> new GregTechConditions().replace(current, index, value), changed -> {
      if (!alive || revision != session.revision()) return;
      raw.setText(changed);
      logger.debug("GregTech condition {}: recipe={}, index={}",
          index == -1 ? "added" : value == null ? "removed" : "updated", session.id(), index);
    }, failure -> {
      if (alive) issues.setText(failure.getMessage());
    });
  }

  private VBox machineProperties(final RecipeDefinition recipe) {
    final var root = new GregTechRecipeMapper().object(recipe.rawJson());
    final var fields = new VBox(6, new Label("Recipe Properties"));
    machineProperties.clear();
    durationProperty(fields, root.at("/duration"));
    for (final String role : List.of("tickInputs", "tickOutputs")) {
      final boolean input = role.equals("tickInputs");
      final String key = root.path(role).has("gtceu:eu") ? "gtceu:eu" : "eu";
      final String group = "/" + role + "/" + key;
      final String pointer = group + "/0/content";
      final var energy = root.at(pointer);
      if (root.at(group).size() == 1) {
        if (energy.isIntegralNumber()) machineProperty(fields, input ? "Energy (EU/t)" : "Energy production (EU/t)", pointer, energy);
        else {
          machineProperty(fields, input ? "Voltage (EU)" : "Output voltage (EU)", pointer + "/voltage", energy.path("voltage"));
          machineProperty(fields, input ? "Amperage" : "Output amperage", pointer + "/amperage", energy.path("amperage"));
        }
      }
      final String computation = "/" + role + "/gtceu:cwu/0/content";
      if (root.at(computation).isIntegralNumber())
        machineProperty(fields, input ? "Computation input (CWU/t)" : "Computation output (CWU/t)", computation, root.at(computation));
    }
    return fields;
  }

  private void machineProperty(final VBox fields, final String label, final String pointer, final com.fasterxml.jackson.databind.JsonNode value) {
    if (!value.isIntegralNumber()) return;
    machineProperties.add(pointer);
    final var field = new TextField(pendingAdvanced.getOrDefault("GT" + pointer, value.asText()));
    field.setAccessibleText(label);
    field.textProperty().addListener((observable, before, after) -> bufferMachineProperty(pointer, after));
    commitOnExit(field);
    fields.getChildren().add(new HBox(8, new Label(label), field));
  }

  private void durationProperty(final VBox fields, final com.fasterxml.jackson.databind.JsonNode value) {
    if (!value.isIntegralNumber()) return;
    final String pointer = "/duration";
    machineProperties.add(pointer);
    final var units = new ComboBox<>(javafx.collections.FXCollections.observableArrayList("Ticks", "Seconds"));
    units.setValue(durationSeconds ? "Seconds" : "Ticks");
    final var field = new TextField(durationDisplay(value.asText()));
    final var formatting = new javafx.beans.property.SimpleBooleanProperty();
    field.setAccessibleText("Duration");
    units.setAccessibleText("Duration unit");
    field.textProperty().addListener((observable, before, after) -> {
      if (formatting.get()) return;
      bufferMachineProperty(pointer, durationSeconds ? durationTicks(after) : after);
    });
    units.valueProperty().addListener((observable, before, after) -> {
      final String ticks = pendingAdvanced.getOrDefault("GT" + pointer, value.asText());
      durationSeconds = "Seconds".equals(after);
      preferences.putBoolean("gregTechDurationSeconds", durationSeconds);
      formatting.set(true);
      try {
        field.setText(durationDisplay(ticks));
      } finally {
        formatting.set(false);
      }
    });
    commitOnExit(field);
    fields.getChildren().add(new HBox(8, new Label("Duration"), field, units));
  }

  private String durationDisplay(final String ticks) {
    if (!durationSeconds) return ticks;
    try {
      return new java.math.BigDecimal(ticks).divide(java.math.BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString();
    } catch (NumberFormatException invalid) {
      return ticks;
    }
  }

  private String durationTicks(final String seconds) {
    try {
      return Integer.toString(new java.math.BigDecimal(seconds.strip()).multiply(java.math.BigDecimal.valueOf(20)).intValueExact());
    } catch (IllegalArgumentException | ArithmeticException invalid) {
      return "";
    }
  }

  private void bufferMachineProperty(final String pointer, final String value) {
    if (!alive) return;
    pendingAdvanced.put("GT" + pointer, value);
    saveButton.setDisable(true);
    state.setText("Press Enter or leave the field to apply the property.");
  }

  private void commitOnExit(final TextField field) {
    field.setOnAction(event -> commitMachineProperties());
    field.focusedProperty().addListener((observable, before, after) -> {
      if (!after && alive && field.getScene() != null) commitMachineProperties();
    });
  }

  private void commitMachineProperties() {
    final var changes = new LinkedHashMap<String, String>();
    for (final var pointer : machineProperties) {
      final String value = pendingAdvanced.get("GT" + pointer);
      if (value == null) continue;
      try {
        final long number = Long.parseLong(value.strip());
        final boolean energy = pointer.endsWith("/voltage") || pointer.contains("/eu/0/content") && pointer.endsWith("/content")
            || pointer.equals("/data/eu_to_start");
        if (number < (energy ? 0 : 1) || pointer.equals("/duration") && number > Integer.MAX_VALUE)
          throw new IllegalArgumentException("out of range");
        changes.put(pointer, Long.toString(number));
      } catch (IllegalArgumentException invalid) {
        issues.setText(pointer.equals("/duration") && durationSeconds
            ? "Duration must be positive and exactly representable in ticks. Use steps of 0.05 seconds."
            : "Enter a valid integer for " + pointer);
        return;
      }
    }
    if (changes.isEmpty()) return;
    final var pending = new LinkedHashMap<>(pendingAdvanced);
    final long revision = session.revision();
    final String current = raw.getText();
    tasks.submit(() -> {
      final var editing = new GregTechRecipeEditing();
      String changed = current;
      for (final var field : changes.entrySet()) changed = editing.replace(changed, field.getKey(), field.getValue());
      return changed;
    }, changed -> {
      if (!alive || revision != session.revision()
          || changes.keySet().stream().anyMatch(pointer -> !Objects.equals(
              pendingAdvanced.get("GT" + pointer), pending.get("GT" + pointer)))) return;
      changes.keySet().forEach(pointer -> pendingAdvanced.remove("GT" + pointer, pending.get("GT" + pointer)));
      raw.setText(changed);
      if (current.equals(changed)) validateDraft();
    }, error -> {
      if (alive) issues.setText(error.getMessage());
    });
  }

  void chooseInput(final String role, final int index) {
    logger.debug("Ingredient picker opened: {} {}[{}] ({})", session.id(), role, index, forms.type(raw.getText()));
    final String initial = role.equals("grid") ? forms.grid(raw.getText()).get(index) : role.equals("shapeless") ? (index < forms.ingredientList(raw.getText()).size() ? forms.ingredientList(raw.getText()).get(index) : "") : forms.fields(raw.getText()).getOrDefault(role, "");
    pickIngredient(initial, json -> patch(text -> {
      if (role.equals("grid")) {
        final var values = new ArrayList<>(forms.grid(text));
        values.set(index, json);
        return forms.shaped(text, values);
      }
      if (role.equals("shapeless")) {
        final var values = new ArrayList<>(forms.ingredientList(text));
        if (index < values.size()) values.set(index, json);
        else values.add(json);
        return forms.shapeless(text, values);
      }
      return forms.patch(text, role, json);
    }));
  }

  void clearInput(final String role, final int index) {
    patch(text -> {
      if (role.equals("grid")) {
        final var values = new ArrayList<>(forms.grid(text));
        values.set(index, "");
        return forms.shaped(text, values);
      }
      if (role.equals("shapeless")) {
        final var values = new ArrayList<>(forms.ingredientList(text));
        if (index < values.size()) values.remove(index);
        return forms.shapeless(text, values);
      }
      return forms.patch(text, role, "{}");
    });
  }

  void chooseOutput() {
    final String type = forms.type(raw.getText());
    final var fields = forms.fields(raw.getText());
    String initial = fields.getOrDefault("result", "");
    final var output = RecipeSlotContent.parseResult(initial);
    if (componentStack && output.id() != null)
      initial = "{\"item\":\"" + output.id() + "\",\"count\":" + output.amount() + "}";
    else if (type.equals("minecraft:stonecutting") && output.id() != null)
      initial = "{\"item\":\"" + output.id() + "\",\"count\":" + fields.getOrDefault("count", "1") + "}";
    final boolean cooking = new CookingRecipeLayoutProvider().find(type).isPresent();
    final boolean objectOutput = initial.stripLeading().startsWith("{");
    new IngredientPicker(getScene().getWindow(), discovery, ResourceKind.ITEM, false, componentStack || !cooking || objectOutput, initial, language)
        .showAndWait().ifPresent(value -> patch(text -> forms.replaceResult(text, value.id(), value.amount())));
  }

  private void restoreDraft(final Deque<String> from, final Deque<String> to) {
    if (saving || from.isEmpty()) return;
    if (!pendingAdvanced.isEmpty()) {
      issues.setText("Apply Advanced fields or Reset draft before Undo/Redo.");
      return;
    }
    to.addFirst(raw.getText());
    restoringDraft = true;
    try {
      raw.setText(from.removeFirst());
    } finally {
      restoringDraft = false;
    }
  }

  void undoDraft(final boolean redo) {
    if (redo) restoreDraft(draftRedo, draftUndo);
    else restoreDraft(draftUndo, draftRedo);
  }

  private void pickIngredient(final String initial, final java.util.function.Consumer<String> selected) {
    new IngredientPicker(getScene().getWindow(), discovery, ResourceKind.ITEM, true, false, initial, language).showAndWait().ifPresent(value -> selected.accept(value.json()));
  }

  private void advancedField(final Pane container, final VanillaRecipeSchema.Field field, final String value) {
    final String name = field.key();
    final var pending = new javafx.beans.property.SimpleStringProperty(pendingAdvanced.getOrDefault(name, value));
    final var input = fieldControl(field, pending);
    input.setAccessibleText(name);
    pending.addListener((o, a, b) -> {
      pendingAdvanced.put(name, b);
      state.setText("Unapplied Advanced fields: " + pendingAdvanced.keySet());
      saveButton.setDisable(true);
    });
    final var error = new Label(preview == null ? "" : preview.validation().issues().stream().filter(issue -> issue.message().toLowerCase(java.util.Locale.ROOT).contains(name)).map(ValidationIssue::message).collect(java.util.stream.Collectors.joining("\n")));
    error.getStyleClass().add("validation-error");
    final var apply = new Button("Apply");
    apply.setOnAction(e -> {
      try {
        if (input instanceof Spinner<?> spinner) spinner.commitValue();
      } catch (RuntimeException invalid) {
        error.setText("Enter a valid value for " + name);
        return;
      }
      final String valueText = pending.get();
      final String current = raw.getText();
      final long revision = session.revision();
      tasks.submit(() -> forms.patch(current, name, valueText), changed -> {
        if (!alive || revision != session.revision()) return;
        if (Objects.equals(pendingAdvanced.get(name), valueText)) pendingAdvanced.remove(name);
        raw.setText(changed);
        if (current.equals(changed)) validateDraft();
      }, failure -> {
        if (alive) {
          error.setText(failure.getMessage());
          issues.setText(failure.getMessage());
        }
      });
    });
    final String caption = switch (name) {
      case "cookingtime" -> "Cooking time (ticks)";
      case "experience" -> "Experience";
      default -> name;
    };
    container.getChildren().add(new VBox(4, new HBox(10, new Label(caption), input, apply), error));
  }

  private Control fieldControl(final VanillaRecipeSchema.Field field, final javafx.beans.property.StringProperty value) {
    try {
      final var parsed = com.google.gson.JsonParser.parseString(value.get());
      if (field.kind() == VanillaRecipeSchema.Kind.BOOLEAN && parsed.isJsonPrimitive() && parsed.getAsJsonPrimitive().isBoolean()) {
        final var check = new CheckBox();
        check.setSelected(parsed.getAsBoolean());
        check.selectedProperty().addListener((o, a, b) -> value.set(Boolean.toString(b)));
        return check;
      }
      if (field.kind() == VanillaRecipeSchema.Kind.ENUM && parsed.isJsonPrimitive()
          && field.choices().contains(parsed.getAsString())) {
        final var choices = new ComboBox<String>(javafx.collections.FXCollections.observableArrayList(field.choices()));
        choices.setValue(parsed.getAsString());
        choices.valueProperty().addListener((o, a, b) -> value.set(new com.google.gson.JsonPrimitive(b).toString()));
        return choices;
      }
      if (field.kind() == VanillaRecipeSchema.Kind.STRING && parsed.isJsonPrimitive() && parsed.getAsJsonPrimitive().isString()) {
        final var text = new TextField(parsed.getAsString());
        text.textProperty().addListener((o, a, b) -> value.set(new com.google.gson.JsonPrimitive(b).toString()));
        return text;
      }
      if (field.kind() == VanillaRecipeSchema.Kind.INTEGER && parsed.isJsonPrimitive() && parsed.getAsJsonPrimitive().isNumber()) {
        final int number = parsed.getAsBigDecimal().intValueExact();
        if (number > 0) {
          final var spinner = new Spinner<Integer>(1, Integer.MAX_VALUE, number);
          spinner.setEditable(true);
          spinner.getEditor().textProperty().addListener((o, a, b) -> value.set(b));
          spinner.valueProperty().addListener((o, a, b) -> value.set(b.toString()));
          return spinner;
        }
      }
    } catch (RuntimeException malformed) {
      // Keep invalid or unrecognized input visible so the user can repair it.
    }
    final var text = new TextField(value.get());
    text.textProperty().bindBidirectional(value);
    return text;
  }

  private String brief(final String value) {
    return value.length() > 180 ? value.substring(0, 180) + "... (full value in Raw JSON)" : value;
  }

  void openDynamicSlot(final RecipeDefinition recipe, final DynamicRecipeEditor.Action slot) {
    new DynamicRecipeEditor().openSlot(this, recipe, slot, discovery, language, this::validateInferredSlot);
  }

  private void applyDynamicField(final java.util.function.UnaryOperator<String> work) {
    try {
      final String before = raw.getText();
      final String after = work.apply(before);
      if (!new RecipeDiffService().compare(before, after).isEmpty()) raw.setText(after);
    } catch (RuntimeException invalid) {
      issues.setText(Objects.toString(invalid.getMessage(), "Invalid field value"));
    }
  }

  private void validateInferredSlot(final InferredRecipeSlots.Slot slot, final java.util.function.UnaryOperator<String> work) {
    if (!slot.pickable() && !slot.structuredEditable()) return;
    validateDynamicChange(work);
  }

  void validateDynamicChange(java.util.function.UnaryOperator<String> work) {
    if (checkingInferredSlot) return;
    final String before = raw.getText();
    final String after;
    try {
      after = work.apply(before);
      if (new RecipeDiffService().compare(before, after).isEmpty()) return;
    } catch (RuntimeException invalid) {
      notifications.show(NotificationBanner.Kind.ERROR, Objects.toString(invalid.getMessage(), "Invalid slot value"));
      return;
    }
    if (!dynamicValidationAvailable.getAsBoolean()) {
      raw.setText(after);
      notifications.show(NotificationBanner.Kind.WARNING, "Draft not verified by the game serializer. Validate in Minecraft before export.");
      return;
    }
    final String recipeId = session.id().toString();
    final long revision = session.revision();
    checkingInferredSlot = true;
    tasks.submit(() -> serializerCheck(recipeId, after),
        diagnostic -> {
          checkingInferredSlot = false;
          if (!alive || revision != session.revision() || !raw.getText().equals(before)) return;
          if (diagnostic.isEmpty()) raw.setText(after);
          else if (SlotValidationBatch.sessionDiagnostic(diagnostic)) {
            raw.setText(after);
            notifications.show(NotificationBanner.Kind.WARNING, "Draft not verified. " + diagnostic);
          }
          else notifications.show(NotificationBanner.Kind.ERROR, "Slot change rejected: " + diagnostic);
        }, error -> {
          checkingInferredSlot = false;
          if (alive) notifications.show(NotificationBanner.Kind.ERROR,
              Objects.toString(error.getMessage(), "Runtime validation unavailable"));
        });
  }

  private String serializerCheck(String id, String json) {
    if (dynamicValidation == null) return "Connect and synchronize to validate this recipe";
    try {
      // Allow the transport's 15 s socket deadline to finish before the UI watchdog.
      return dynamicValidation.apply(id, json).orTimeout(20, java.util.concurrent.TimeUnit.SECONDS).join();
    } catch (java.util.concurrent.CompletionException failure) {
      for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
        if (cause instanceof java.util.concurrent.TimeoutException || cause instanceof java.net.SocketTimeoutException)
          return "TimeoutException: Return to Minecraft, resume the world and retry validation.";
        if (cause instanceof java.net.SocketException || cause instanceof java.io.EOFException)
          return "Connect and synchronize again to validate this recipe.";
      }
      throw failure;
    }
  }

  private void patch(final java.util.function.UnaryOperator<String> work) {
    final long revision = session.revision();
    final String current = raw.getText();
    tasks.submit(() -> {
      final var value = work.apply(current);
      return new RecipeDiffService().compare(current, value).isEmpty() ? current : value;
    }, value -> {
      if (alive && revision == session.revision()) raw.setText(value);
    }, error -> {
      if (alive) issues.setText(error.getMessage());
    });
  }

  private boolean canAuthor(final RecipeDefinition recipe) {
    if (recipe == null) return true;
    if (dynamicSource.isDraft(session.source()))
      return forms.type(session.originalJson()).equals(recipe.type().displayId());
    if (recipe.type().displayId().startsWith("gtceu:"))
      return new GregTechIntegration().capabilities(integration).enabled("Visual Editing");
    if (dev.recipeeditor.integrations.ModdedRecipeSchema.declared(recipe.type().displayId()))
      return dev.recipeeditor.integrations.ModdedRecipeSchema.editable(recipe, integration).isPresent();
    return recipe.type().location().flatMap(new dev.recipeeditor.integrations.ProjectRecipeAdapters().registry()::find).map(adapter -> adapter.capabilities(recipe).supports(dev.recipeeditor.integrations.api.RecipeTypeCapabilities.Feature.CAN_EDIT)).orElse(true);
  }

  private void save() {
    save(saved, !dynamicSource.isDraft(session.source()) || dynamicValidationAvailable.getAsBoolean());
  }

  private boolean savedPending() {
    return dynamicSource.isPending(session.source()) && editor.effective().findById(session.id()).stream()
        .anyMatch(recipe -> dynamicSource.isPending(recipe.source()));
  }

  private void save(final Runnable afterSave) {
    save(afterSave, !dynamicSource.isDraft(session.source()) || dynamicValidationAvailable.getAsBoolean());
  }

  private void save(final Runnable afterSave, final boolean validateRuntime) {
    if (saving || saveButton.isDisabled() || migrationSaved || preview == null || !canAuthor(preview.validation().recipe()) || !preview.validation().valid() || !pendingAdvanced.isEmpty())
      return;
    final String text;
    try {
      text = RecipeLoadConditions.preserve(session.originalJson(), raw.getText());
    } catch (IllegalArgumentException invalid) {
      issues.setText(invalid.getMessage());
      return;
    }
    final String target = migrationId.getText();
    final var pendingResearch = java.util.Map.copyOf(researchDrafts);
    saving = true;
    saveButton.setDisable(true);
    final var catalog = machines;
    final var pendingReason = new java.util.concurrent.atomic.AtomicReference<String>();
    tasks.submit(() -> {
      final var migration = checkMigration(text, target, catalog);
      if (!migration.issues().isEmpty()) throw new IllegalArgumentException(String.join("\n", migration.issues()));
      final var source = session.source();
      final var valid = editor.validator().validate(migration.target(), text, source);
      if (dynamicSource.isDraft(source)) {
        if (!valid.valid()) throw new IllegalArgumentException(valid.issues().toString());
        if (!forms.type(session.originalJson()).equals(valid.recipe().type().displayId()))
          throw new IllegalArgumentException("Changing the serializer requires a new recipe");
        var replacement = valid.recipe();
        final String diagnostic = validateRuntime ? serializerCheck(migration.target().toString(), text) : "";
        if (!diagnostic.isEmpty() && !SlotValidationBatch.sessionDiagnostic(diagnostic))
          throw new IllegalArgumentException(diagnostic);
        if (validateRuntime && diagnostic.isEmpty()) {
          replacement = editor.validator().validate(migration.target(), text,
              dynamicSource.validated(source, migration.target(), text)).recipe();
        } else {
          pendingReason.set(diagnostic);
          replacement = editor.validator().validate(migration.target(), text,
              dynamicSource.unvalidated(source, migration.target())).recipe();
        }
        if (creating && editor.effective().findById(session.id()).isEmpty()) editor.create(replacement);
        else editor.update(session.id(), replacement);
        return false;
      }
      if (!valid.valid()) throw new IllegalArgumentException(valid.issues().toString());
      checkUniqueDisassemblyCell(valid.recipe());
      final boolean moved = !session.id().equals(migration.target());
      final var linked = new GregTechRecipeMapper().object(text).path("recipeConditions");
      GregTechResearch.Link research = null;
      for (final var condition : linked) for (final var entry : condition.path("research")) {
        final String id = entry.path("research_id").asText(entry.path("researchId").asText());
        if (pendingResearch.containsKey(id)) research = pendingResearch.get(id);
      }
      if (research != null) {
        if (moved) throw new IllegalArgumentException("Save the research before changing the recipe ID");
        editor.saveWithResearch(valid.recipe(), research.recipe(), research.key().id(),
            creating && editor.effective().findById(session.id()).isEmpty());
      } else if (moved && (!creating || editor.status(session.id()) == RecipeModificationStatus.CREATED))
        editor.migrate(session.id(), valid.recipe());
      else if (creating && editor.effective().findById(session.id()).isEmpty()) editor.create(valid.recipe());
      else editor.update(session.id(), valid.recipe());
      return moved;
    }, moved -> {
      saving = false;
      migrationSaved = moved;
      if (!raw.getText().equals(text)) raw.setText(text);
      session.markSaved(text);
      logger.debug("Recipe draft saved: {}", session.id());
      if (pendingReason.get() == null)
        notifications.show(NotificationBanner.Kind.SUCCESS, "Recipe saved to project memory. Use Save Project to persist it to disk.");
      else notifications.show(NotificationBanner.Kind.WARNING, "Draft saved in memory without serializer verification. "
          + pendingReason.get() + " Save the project and validate in Minecraft before export.");
      afterSave.run();
      if (alive) validateDraft();
    }, error -> {
      saving = false;
      issues.setText(error.getMessage());
      saveButton.setDisable(false);
      notifications.show(NotificationBanner.Kind.ERROR, "Recipe could not be saved. Review validation details.");
    });
  }

  private void checkUniqueDisassemblyCell(final RecipeDefinition recipe) {
    if (!recipe.type().displayId().equals(StorageCellDisassemblySchema.TYPE) || recipe.inputs().isEmpty()
        || !(recipe.inputs().getFirst() instanceof IngredientDefinition.Item cell)) return;
    final boolean duplicate = editor.effective().findRecipesUsing(cell.id()).stream()
        .anyMatch(existing -> existing.type().equals(recipe.type()) && !existing.id().equals(recipe.id()));
    if (duplicate) throw new IllegalArgumentException("This cell already has a disassembly recipe. Edit that recipe instead.");
  }

  static HBox typeSelector(final String current, final String language,
                           final dev.recipeeditor.integrations.api.IntegrationContext context,
                           final java.util.function.Consumer<String> change) {
    final var format = new dev.recipeeditor.integrations.MinecraftCompatibilityRegistry()
        .find(context.minecraftVersion()).filter(dev.recipeeditor.integrations.RecipeFormatAdapter::editingSupported);
    if (format.isEmpty()) return null;
    final var targets = new VanillaRecipeConversion(format.get().vanillaSchema()).targets(current);
    if (targets.isEmpty()) return null;
    final var picker = new ComboBox<String>();
    picker.setId("recipe-type-selector");
    picker.getItems().add(current);
    picker.getItems().addAll(targets);
    final var names = new RecipeTypeDisplayNameResolver();
    picker.setConverter(new javafx.util.StringConverter<>() {
      @Override
      public String toString(final String type) {
        if (type == null) return "";
        final String label = names.name(type, language);
        return label.equals(type) ? RecipeTypeDisplayNameResolver.readablePath(type) : label;
      }

      @Override
      public String fromString(final String text) {
        return text;
      }
    });
    picker.setValue(current);
    picker.setOnAction(event -> {
      final var target = picker.getValue();
      if (target != null && !current.equals(target)) {
        picker.setValue(current);
        change.accept(target);
      }
    });
    return new HBox(8, new Label("Recipe Type"), picker);
  }

  static HBox machineSelector(final String type, final List<GregTechMachineCatalog.Machine> machines,
                              final dev.recipeeditor.integrations.api.IntegrationContext context,
                              final java.util.function.Consumer<GregTechMachineCatalog.Machine> change) {
    if (!"7.1.4".equals(context.mods().get("gtceu"))
        || !"2001.6.4-build.120".equals(context.mods().get("kubejs"))) return null;
    final var selected = ResourceLocation.parse(type);
    final var exporter = new GregTechRecipeExporter();
    final var targets = machines.stream().filter(machine -> machine.id().equals(selected)
        || "7.1.4".equals(machine.observedVersion()) && !machine.limits().isEmpty()
        && machine.schemaObserved()
        && exporter.supportsMachine(machine.id().toString())).toList();
    return targets.stream().noneMatch(machine -> machine.id().equals(selected)) || targets.size() < 2
        ? null : new GregTechMachineSelector(targets, selected, change);
  }

  void convertMachine(final GregTechMachineCatalog.Machine machine) {
    if (saving || !pendingAdvanced.isEmpty()) {
      issues.setText("Apply pending recipe properties before converting.");
      return;
    }
    if (!machine.schemaObserved()) {
      issues.setText("The snapshot does not contain a verified KubeJS schema for " + machine.id());
      return;
    }
    final var result = new RecipeTypeMigrationService().preview(raw.getText(), session.id(), machine, integration);
    if (!result.compatible()) {
      issues.setText(String.join("\n", result.issues()));
      return;
    }
    raw.setText(result.json());
  }

  record MachineEdit(String role, String capability, int index, int limit, String initial, int circuit,
                     GregTechSlotChance chance,
                     boolean arrayFluid, boolean gt8, GregTechAmountRange range, GregTechComponentMatch components,
                     IngredientPicker.Timing timing, Integer tickLimit, String complexIngredient) {
    boolean input() {
      return role.equals("inputs") || role.equals("tickInputs");
    }

    String configurationPath() {
      return "/" + role + "/" + (gt8 ? "gtceu:" : "") + capability + "/" + index
          + (gt8 ? "/content/ingredient/configuration" : "/content/configuration");
    }

    String withTiming(final GregTechSlotEditing editor, final String raw, final boolean perTick) {
      if (timing.perTick() == perTick) return raw;
      if (!timing.canSwitch()) throw new IllegalArgumentException("This machine does not allow switching this ingredient's timing");
      return editor.moveTiming(raw, role, capability, index, limit, tickLimit, gt8);
    }
  }

  static void configureMachineSlots(final RecipeLayoutRenderer view, final GregTechMachineCatalog.Machine machine,
                                    final String raw, final java.util.function.BiConsumer<MachineEdit, Boolean> action) {
    final var root = new GregTechRecipeMapper().object(raw);
    final var slots = new GregTechSlotEditing();
    final var capacities = new GregTechMachineSlots();
    view.machineSlots((slot, address) -> {
      final var category = capacities.category(address.group()).orElse(null);
      if (category == null || address.index() < 0) return;
      final var resolved = capacities.address(category, machine, root, address.index());
      final var limit = category.limit(machine);
      final int used = category.entries(root, machine, false).size() + category.entries(root, machine, true).size();
      if (resolved.isEmpty()) {
        slot.describeTooltip("", limit == null ? "\nRead only: capacity was not captured" :
            "\nUnavailable for editing · Used: " + used + " / " + limit);
        return;
      }
      final var coordinate = resolved.get();
      if (coordinate.occupied() ? coordinate.index() != address.recipeIndex() || coordinate.perTick() != address.perTick()
          : address.recipeIndex() >= 0) {
        slot.describeTooltip("", "\nRead only: the displayed ingredient differs from the editable codec address");
        return;
      }
      final String role = category.role(coordinate.perTick()), capability = category.capability;
      final int index = coordinate.index();
      final boolean gt8 = category.gt8(machine);
      final boolean input = category.direction == dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction.INPUT;
      final var entries = category.entries(root, machine, coordinate.perTick());
      final var wrapper = entries.path(index);
      final var content = wrapper.path("content");
      final var circuit = new GregTechCircuit().configuration(gt8 ? content.path("ingredient") : content);
      final String initial = slots.flat(content, capability);
      final boolean complex = coordinate.occupied() && initial.isEmpty() && circuit.isEmpty();
      final var timing = new IngredientPicker.Timing(coordinate.perTick(),
          capacities.canSwitchTiming(category, machine, root, coordinate));
      if (complex && !timing.canSwitch()) {
        slot.describeTooltip("", "\nRead only: unsupported occupied ingredient. Original JSON is preserved.");
        return;
      }
      final var chance = GregTechSlotChance.inspect(machine.observedVersion(), input, wrapper).orElse(null);
      final var edit = new MachineEdit(role, capability, index, limit,
          initial, circuit.orElse(-1), chance, !coordinate.occupied() && "7.5.3".equals(machine.observedVersion()), gt8,
          gt8 ? slots.range(content).orElse(null) : null, gt8 ? slots.components(content, capability).orElse(null) : null,
          timing, category.tickLimit(machine), complex ? wrapper.toPrettyString() : "");
      slot.describeTooltip("", "\n" + category.label + " · Used: " + used + " / " + limit);
      if (!coordinate.occupied()) slot.emptyAvailable();
      slot.editable(() -> action.accept(edit, false),
          coordinate.occupied() ? () -> action.accept(edit, true) : null);
    });
  }

  void editMachineSlot(final MachineEdit slot, final boolean clear) {
    if (saving || !pendingAdvanced.isEmpty()) {
      issues.setText("Apply pending recipe properties first.");
      return;
    }
    final var editing = new GregTechSlotEditing();
    if (clear) {
      patch(rawJson -> editing.remove(rawJson, slot.role(), slot.capability(), slot.index(), slot.gt8()));
      return;
    }
    if (slot.circuit() >= 0) {
      circuitConfiguration(slot.circuit(), slot.timing()).ifPresent(selected -> patch(text ->
          slot.withTiming(editing, new GregTechRecipeEditing().replace(text, slot.configurationPath(),
              Integer.toString(selected.configuration())), selected.perTick())));
      return;
    }
    if (!slot.complexIngredient().isEmpty()) {
      IngredientPicker.editTiming(getScene().getWindow(), slot.capability().equals("fluid"), slot.timing(), slot.complexIngredient())
          .ifPresent(selected -> patch(text -> slot.withTiming(editing, text, selected)));
      return;
    }
    final var kind = slot.capability().equals("fluid") ? ResourceKind.FLUID : ResourceKind.ITEM;
    logger.debug("GregTech visual slot editor opened: {} {}.{}[{}]", session.id(), slot.role(), slot.capability(), slot.index());
    final boolean allowTag = slot.input() || RecipeSlotContent.parse(slot.initial()).kind() == RecipeSlotContent.Kind.TAG;
    new IngredientPicker(getScene().getWindow(), discovery, kind, allowTag, true, slot.initial(), language,
        slot.chance(), slot.gt8(), slot.range(), slot.components(), slot.timing())
        .showAndWait().ifPresent(pick -> {
          if (slot.gt8() && slot.input() && !pick.tag() && kind == ResourceKind.ITEM
              && pick.components() == null && pick.range() == null && pick.id().toString().equals(GregTechCircuit.PREVIEW_ITEM)) {
            circuitConfiguration(0, null).ifPresent(configuration -> patch(text -> slot.withTiming(editing,
                editing.replaceGt8Circuit(text, slot.role(), slot.index(), slot.limit(), configuration.configuration()),
                pick.perTick())));
            return;
          }
          patch(text -> {
            final var reference = (com.fasterxml.jackson.databind.node.ObjectNode) new GregTechRecipeMapper().object(pick.json()).deepCopy();
            reference.remove(List.of("amount", "nbt"));
            if (pick.chance() != null) logger.debug("GregTech slot chance updated: {} {}.{}[{}] {} {}% boost={}",
                session.id(), slot.role(), slot.capability(), slot.index(), pick.chance().mode(), pick.chance().percent(), pick.chance().boost());
            final String updated = editing.replace(text, slot.role(), slot.capability(), slot.index(), slot.limit(), reference.toString(),
                pick.amount(), pick.chance(), slot.arrayFluid(), slot.gt8(), pick.range(), pick.components());
            return slot.withTiming(editing, updated, pick.perTick());
          });
        });
  }

  private record CircuitEdit(int configuration, boolean perTick) {}

  private Optional<CircuitEdit> circuitConfiguration(final int initial, final IngredientPicker.Timing timing) {
    final var dialog = new Dialog<CircuitEdit>();
    dialog.initOwner(getScene().getWindow());
    dialog.setTitle("Integrated Circuit configuration");
    new UiTheme().apply(dialog.getDialogPane());
    final var value = new Spinner<Integer>(GregTechCircuit.MIN, GregTechCircuit.MAX, initial);
    final var options = new VBox(8, value);
    final var perTick = timing == null ? new CheckBox() : timing.control();
    if (timing != null && (timing.canSwitch() || timing.perTick())) options.getChildren().add(perTick);
    dialog.getDialogPane().setContent(options);
    dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
    dialog.setResultConverter(button -> button == ButtonType.OK ? new CircuitEdit(value.getValue(), perTick.isSelected()) : null);
    return dialog.showAndWait();
  }

  void convertType(final String target) {
    if (saving || !pendingAdvanced.isEmpty()) {
      issues.setText("Apply pending recipe properties before converting.");
      return;
    }
    if (!alive || getScene() == null) return;
    final var owner = getScene().getWindow();
    final String original = raw.getText();
    try {
      logger.debug("Recipe conversion started: {} {} -> {}", session.id(), forms.type(original), target);
      final var inputs = conversion.inputs(original);
      int chosen = -1;
      if (conversion.needsInputChoice(target, inputs)) {
        logger.debug("Recipe conversion requires user input: {} -> {}", session.id(), target);
        final var options = new ArrayList<String>();
        for (int index = 0; index < inputs.size(); index++) options.add((index + 1) + " · " + inputs.get(index));
        final var choose = new ChoiceDialog<String>(null, options);
        choose.initOwner(owner);
        new UiTheme().apply(choose.getDialogPane());
        choose.setTitle("Convert Recipe");
        choose.setHeaderText(target + " has one input slot");
        choose.setContentText("Input to keep:");
        final var accept = choose.getDialogPane().lookupButton(ButtonType.OK);
        accept.disableProperty().bind(choose.selectedItemProperty().isNull());
        final var selected = choose.showAndWait();
        if (!alive || selected.isEmpty()) return;
        chosen = options.indexOf(selected.orElseThrow());
      }
      final var converted = conversion.preview(original, target, chosen);
      if (!converted.unmapped().isEmpty()) {
        final var apply = new ButtonType("Apply Conversion", ButtonBar.ButtonData.OK_DONE);
        final var confirm = new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION,
            "From " + forms.type(original) + " to " + target + "\n\nWill not be carried over:\n" +
                String.join("\n", converted.unmapped()), apply, ButtonType.CANCEL));
        confirm.initOwner(owner);
        confirm.setTitle("Confirm Conversion");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != apply || !alive) return;
      }
      raw.setText(converted.json());
    } catch (IllegalArgumentException invalid) {
      issues.setText(invalid.getMessage());
    }
  }
}
