package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;

import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.function.Consumer;

/** Loads sprites from the active pack. No mod classes or bundled copies of mod assets. */
record AstralIcons(DiscoveryResult discovery, TextureResourceService textures) {
  // Astral Sorcery 2.0.3.59 ColorsAS. Prismatic uses the original sprite without a fixed tint.
  private static final Map<String, Integer> COLORS = Map.ofEntries(
      Map.entry("aevitas", 3073024), Map.entry("armara", 12041144), Map.entry("discidia", 14686467),
      Map.entry("evorsio", 10486016), Map.entry("vicio", 48557), Map.entry("virel", 16755234),
      Map.entry("solyn", 16777164), Map.entry("nullae", 13369548), Map.entry("caldor", 3368618),
      Map.entry("hyle", 6711911), Map.entry("dynamis", 5227511), Map.entry("aion", 9323693),
      Map.entry("akasha", 6174129));

  static String color(String id) {
    return "#%06x".formatted(COLORS.getOrDefault(ResourceLocation.parse(id).path(), 0xffffff));
  }

  private void load(String path, Consumer<Image> draw) {
    var sources = discovery.registry().assetCatalog().texture(path);
    if (sources.size() != 1) return;
    textures.loadAsync(sources.getFirst(), discovery.selectedRoot()).thenAccept(bytes -> {
      if (bytes.length == 0) return;
      var image = new Image(new ByteArrayInputStream(bytes));
      if (!image.isError()) Platform.runLater(() -> draw.accept(image));
    });
  }

  private StackPane placeholder(String name, int size) {
    var box = new StackPane(new Label("✦"));
    box.setMinSize(size, size);
    box.setPrefSize(size, size);
    box.setMaxSize(size, size);
    box.setAccessibleText(name);
    Tooltip.install(box, new Tooltip(name));
    return box;
  }

  Node star(String id, int size) {
    var key = ResourceLocation.parse(id);
    return sprite(key.namespace() + ":lumen/" + key.path(), id, size, color(id));
  }

  Node sprite(String path, String name, int size, String tint) {
    var box = placeholder(name, size);
    load(path, image -> {
      var canvas = new Canvas(size, size);
      var g = canvas.getGraphicsContext2D();
      g.setImageSmoothing(false);
      if (tint == null) g.drawImage(image, 0, 0, size, size);
      else {
        var ink = Color.web(tint);
        var pixels = image.getPixelReader();
        var w = (int) image.getWidth();
        var h = (int) image.getHeight();
        for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
          var p = pixels.getColor(x * w / size, y * h / size);
          g.getPixelWriter().setColor(x, y, Color.color(p.getRed() * ink.getRed(), p.getGreen() * ink.getGreen(),
              p.getBlue() * ink.getBlue(), p.getOpacity()));
        }
      }
      box.getChildren().setAll(canvas);
    });
    return box;
  }

  private JsonObject model(String id) {
    var files = discovery.registry().assetCatalog().modelDefinitions(ResourceLocation.parse(id));
    return files.size() == 1 ? JsonParser.parseString(files.getFirst().text()).getAsJsonObject() : new JsonObject();
  }

  // Block machine sprites are UV atlases. Project visible cuboid faces instead of displaying the atlas.
  Node result(dev.recipeeditor.recipeengine.RecipeDefinition recipe, int size) {
    String type = recipe.type().displayId();
    if (!type.equals("astralsorcery:lumen_generation") && !type.equals("astralsorcery:lumen_crystallization"))
      return null;
    boolean crystal = type.endsWith("crystallization");
    try {
      var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
      String id = root.get(crystal ? "lumen_to_crystallize" : "produced_lumen").getAsString();
      return crystal ? cluster(id, size) : star(id, size);
    } catch (RuntimeException malformed) {
      return null;
    }
  }

  Node cluster(String id, int size) {
    var cluster = machine("lumen_crystal_cluster", size);
    var star = star(id, size / 2);
    StackPane.setAlignment(star, javafx.geometry.Pos.BOTTOM_RIGHT);
    return new StackPane(cluster, star);
  }

  Node machine(String name, int size) {
    var id = "astralsorcery:" + name;
    var box = placeholder(id, size);
    try {
      var item = model("astralsorcery:item/" + name);
      var block = model(switch (name) {
        case "lumen_crystal_cluster" -> "astralsorcery:block/lumen_crystal_cluster/lumen_crystal_cluster_4_combined";
        case "gem_crystal_cluster", "celestial_crystal_cluster" ->
            item.getAsJsonArray("overrides").get(0).getAsJsonObject().get("model").getAsString();
        default -> item.get("parent").getAsString();
      });
      var faces = faces(block);
      var images = new HashMap<String, Image>();
      var canvas = new Canvas(size, size);
      faces.stream().map(Face::texture).distinct().limit(12).forEach(path -> load(path, image -> {
        images.put(path, image);
        var g = canvas.getGraphicsContext2D();
        g.setImageSmoothing(false);
        g.clearRect(0, 0, size, size);
        g.save();
        g.translate(size / 2., size * .72);
        g.scale(size / 34., size / 34.);
        for (var face : faces) if (images.containsKey(face.texture)) face.draw(canvas, images.get(face.texture));
        g.restore();
        box.getChildren().setAll(canvas);
      }));
      if (!faces.isEmpty()) return box;
    } catch (RuntimeException invalid) {
      // A replacement resource pack can supply a generated item or a custom model loader.
    }
    return sprite("astralsorcery:item/" + name, id, size, null);
  }

  private static List<Face> faces(JsonObject block) {
    var result = new ArrayList<Face>();
    var elements = block.getAsJsonArray("elements");
    if (elements == null || elements.size() > 128) return result;
    for (var part : elements) {
      var obj = part.getAsJsonObject();
      var a = obj.getAsJsonArray("from");
      var b = obj.getAsJsonArray("to");
      double x = a.get(0).getAsDouble(), y = a.get(1).getAsDouble(), z = a.get(2).getAsDouble();
      double X = b.get(0).getAsDouble(), Y = b.get(1).getAsDouble(), Z = b.get(2).getAsDouble();
      for (String side : List.of("south", "east", "up")) {
        var f = obj.getAsJsonObject("faces").getAsJsonObject(side);
        if (f == null || !f.has("uv")) continue;
        var path = block.getAsJsonObject("textures").get(f.get("texture").getAsString().substring(1));
        if (path == null) continue;
        double left = side.equals("east") ? X : x, back = side.equals("south") ? Z : z;
        result.add(new Face(path.getAsString(), f.getAsJsonArray("uv"), (x+X+z+Z+y+Y)/2,
            left-back, (left+back-16)*.5-Y, side, X-x, Z-z, Y-y));
      }
    }
    result.sort(Comparator.comparingDouble(Face::depth));
    return result;
  }

  private record Face(String texture, JsonArray uv, double depth, double x, double y, String side,
                      double width, double length, double height) {
    void draw(Canvas canvas, Image image) {
      double u = uv.get(0).getAsDouble(), v = uv.get(1).getAsDouble();
      double du = uv.get(2).getAsDouble()-u, dv = uv.get(3).getAsDouble()-v;
      if (du == 0 || dv == 0) return;
      var g = canvas.getGraphicsContext2D();
      g.save();
      g.translate(x, y);
      switch (side) {
        case "up" -> g.transform(width, .5*width, -length, .5*length, 0, 0);
        case "south" -> g.transform(width, .5*width, 0, height, 0, 0);
        default -> g.transform(-length, .5*length, 0, height, 0, 0);
      }
      if (du < 0) { g.translate(1, 0); g.scale(-1, 1); }
      if (dv < 0) { g.translate(0, 1); g.scale(1, -1); }
      double sx = image.getWidth()/16., sy = image.getHeight()/16.;
      g.drawImage(image, Math.min(u,u+du)*sx, Math.min(v,v+dv)*sy, Math.abs(du)*sx, Math.abs(dv)*sy, 0, 0, 1, 1);
      g.restore();
    }
  }
}
