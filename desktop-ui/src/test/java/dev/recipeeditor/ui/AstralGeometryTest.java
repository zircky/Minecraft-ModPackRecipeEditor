package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
class AstralGeometryTest {
  @Test void slotsStayAnchoredAcrossHeaderModesSelectionAndIngredientCounts() throws Exception {
    FxLayoutTestSupport.run(() -> {
      try (var textures = new TextureResourceService()) {
        for (int count : new int[]{1, 2}) for (boolean editing : new boolean[]{false, true}) {
          var data = JsonParser.parseString("""
              {"type":"astralsorcery:liquid_starlight","input":{"item":"minecraft:stone"},
               "other_inputs":[],"output_modifiers":[]}
              """).getAsJsonObject();
          for (int i = 0; i < count; i++) data.getAsJsonArray("other_inputs").add(data.get("input").deepCopy());
          var parent = new VBox(editing ? 12 : 10, new Label("Recipe"));
          parent.setPadding(new Insets(16));
          if (editing) parent.getChildren().add(new Label("Draft"));
          AstralRecipeView.intro(parent);
          parent.getChildren().add(new AstralRecipeView(data, FxLayoutTestSupport.discovery(), textures,
              "en_us", op -> fail(), ResourceLocation.parse("astralsorcery:test"), null).render());
          new UiTheme().apply(new Scene(parent, 850, 650));
          parent.applyCss();
          parent.layout();
          check(parent, "astral-input--1", 16);
          check(parent, "astral-other_inputs-0", 80);
          if (count == 2) check(parent, "astral-other_inputs-1", 137);
        }
      }
    });
  }

  private static void check(VBox parent, String id, int x) {
    var slot = (RecipeSlotView) parent.lookup("#" + id);
    for (boolean selected : new boolean[]{false, true, false}) {
      slot.setSelected(selected);
      parent.applyCss();
      parent.layout();
      var bounds = slot.localToScene(slot.getLayoutBounds());
      assertEquals(x, bounds.getMinX(), id);
      assertEquals(222, bounds.getMinY(), id);
      assertEquals(52, bounds.getWidth());
      assertEquals(52, bounds.getHeight());
    }
  }

  @Test void transmutationPatchesOnlyTheSelectedProperty() throws Exception {
    FxLayoutTestSupport.run(() -> {
      try (var textures = new TextureResourceService()) {
        var data = JsonParser.parseString("""
            {"type":"astralsorcery:focal_transmutation","color":-16728659,"input_display_stacks":[{"item":"minecraft:stone"}],
             "output_states":[{"data":{"Name":"minecraft:stone"},"weight":1}],"input_predicates":[]}
            """).getAsJsonObject();
        var edits = new ArrayList<String>();
        var view = new AstralRecipeView(data, FxLayoutTestSupport.discovery(), textures,
            "en_us", op -> edits.add(op.apply(data.toString())), ResourceLocation.parse("astralsorcery:test"), null).render();
        var hex = (TextField) view.lookup("#astral-argb");
        assertEquals("#FF00BDAD", hex.getText());
        hex.setText("#INVALID");
        hex.fireEvent(new ActionEvent());
        var weight = (TextField) view.lookup("#astral-weight-0");
        weight.setText("0");
        weight.fireEvent(new ActionEvent());
        assertTrue(edits.isEmpty());
        hex.setText("#FFFFFFFF");
        hex.fireEvent(new ActionEvent());
        hex.fireEvent(new ActionEvent());
        weight.setText("3");
        weight.fireEvent(new ActionEvent());
        assertEquals(2, edits.size());
        var recolored = data.deepCopy();
        recolored.addProperty("color", -1);
        assertEquals(recolored, JsonParser.parseString(edits.getFirst()));
        var weighted = data.deepCopy();
        weighted.getAsJsonArray("output_states").get(0).getAsJsonObject().addProperty("weight", 3);
        assertEquals(weighted, JsonParser.parseString(edits.getLast()));
      }
    });
  }
}
