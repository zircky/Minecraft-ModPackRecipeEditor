package dev.recipeeditor.companionserver;

import dev.recipeeditor.companionprotocol.RuntimeData;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MaterialApiTest {
  public static class Old {
    public String getResourceLocation() { return "test:iron"; }
    public String getLocalizedName() { return "Iron"; }
    public String getUnlocalizedName() { return "test.iron"; }
    public String getFlags() { return "A"; }
    public String getProperties() { return ""; }
    public String getChemicalFormula() { return "Fe"; }
    public List<?> getMaterialComponents() { return List.of(); }
    public boolean hasFluid() { return false; }
  }
  public static final class Modern extends Old {
    public String getID() { return "test:iron"; }
  }
  public static final class Broken {
    public int getID() { return 1; }
  }
  public static final class Manager {
    public static final Manager materialManager = new Manager();
    public Collection<?> getRegisteredMaterials() { return List.of(new Old()); }
  }
  public static final class Registry {
    public static final List<?> MATERIALS = List.of(new Modern());
  }
  public static final class Prefix { public final String name = "dust"; }
  public record Entry(Old material, Prefix tagPrefix) {
    public static Entry getMaterialEntry(Object item) { return new Entry(new Old(), new Prefix()); }
  }

  static final class Bridge extends MaterialCollector {
    final List<String> diagnostics = new ArrayList<>();
    final List<RuntimeData.Material> rows = new ArrayList<>();
    final Map<String, Class<?>> classes = new HashMap<>(Map.of("Material", Old.class, "GTCEuAPI", Manager.class,
        "TagPrefix", Prefix.class, "MaterialEntry", Entry.class, "ChemicalHelper", Entry.class,
        "PropertyKey", Object.class, "FluidStorageKey", Object.class));

    @Override Class<?> resolve(String name) throws ClassNotFoundException {
      var type = classes.get(name.substring(name.lastIndexOf('.') + 1));
      if (type == null) throw new ClassNotFoundException(name);
      return type;
    }
    protected void registrations(Consumer<Object> items, Consumer<Object> blocks) { items.accept("test:dust"); }
    protected String resource(Object value, RuntimeData.Kind kind) { return value.toString(); }
    protected Object parent(Object value) { return value; }
    protected String display(Object component, Map<String, String> metadata) { return component.toString(); }
    protected void addFluid(List<RuntimeData.MaterialForm> forms, String prefix, Object fluid) { fail(); }
    String run(String version) {
      schedule(version, false, Object.class, String.class, rows::add, diagnostics).forEach(Runnable::run);
      return String.join("\n", diagnostics);
    }
  }

  @Test void managerAndRegisteredForms() {
    var bridge = new Bridge();
    assertTrue(bridge.run("7.5.3").contains("[VERIFIED_VERSION]"), bridge.diagnostics.toString());
    assertEquals("test:dust", bridge.rows.get(0).forms().get(0).resourceId());
    assertTrue(new Bridge().run("7.6.1").contains("not in the verified list; probed compatible"));
  }

  @Test void differentHashAndModernRegistryWithLegacyId() {
    var bridge = new Bridge();
    bridge.classes.put("GTRegistries", Registry.class);
    String log = bridge.run("8.0.0-SNAPSHOT+abc");
    assertTrue(log.contains("OK registry.GTRegistries.MATERIALS"));
    assertTrue(log.contains("OK Material.getResourceLocation"));
    assertTrue(log.contains("[PROBED_COMPATIBLE]"));
    assertTrue(log.contains("family 8.0.0-SNAPSHOT"));
    assertTrue(MaterialApi.status("8.0.0-SNAPSHOT+d49b430", true, 1, 0).contains("VERIFIED_VERSION"));
  }

  @Test void modernIdPreferredAndBrokenReturnRejected() throws Exception {
    var bridge = new Bridge();
    bridge.classes.put("GTRegistries", Registry.class);
    bridge.classes.put("Material", Modern.class);
    assertEquals("getID", MaterialApi.discover(bridge::resolve, String.class).id().getName());
    bridge.classes.put("Material", Broken.class);
    String log = bridge.run("7.5.3");
    assertTrue(log.contains("[UNSUPPORTED]") && log.contains("getID") && log.contains("getResourceLocation"), log);
    assertTrue(bridge.rows.isEmpty());
  }

  @Test void renamedRegistryReportsBothFailedPaths() {
    var bridge = new Bridge();
    bridge.classes.remove("GTCEuAPI");
    String log = bridge.run("7.5.3");
    assertTrue(log.contains("[UNSUPPORTED]") && log.contains("GTRegistries.MATERIALS") && log.contains("materialManager"), log);
    assertTrue(bridge.rows.isEmpty());
  }

  @Test void missingOptionalClassPreservesRowAndPartialStatusAcrossViewerRefresh() {
    var bridge = new Bridge();
    bridge.classes.remove("PropertyKey");
    String log = bridge.run("7.5.3");
    assertTrue(log.contains("[PARTIAL]") && log.contains("PropertyKey"), log);
    assertEquals("Fe", bridge.rows.get(0).metadata().get("formula"));
    var snapshot = new RuntimeData.Snapshot(2, "test", true,
        new RuntimeData.Environment("session", "dir", "1.20.1", "FORGE", "47", "0.2.2", 1, "today"),
        List.of(), List.of(), List.of(), List.of(), bridge.diagnostics);
    assertTrue(snapshot.viewerCollectionFailure().isEmpty());
    assertTrue(snapshot.withViewerCollection(List.of(), List.of(), "").collectionFailure().orElseThrow().contains("PropertyKey"));
  }
}
