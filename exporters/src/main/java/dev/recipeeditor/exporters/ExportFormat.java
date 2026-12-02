package dev.recipeeditor.exporters;

public enum ExportFormat {
  AUTO("Automatic"), DATAPACK("Datapack JSON"), KUBEJS("KubeJS"), CRAFTTWEAKER("CraftTweaker"),
  KUBEJS_JSON("KubeJS JSON"), KUBEJS_JAVASCRIPT("KubeJS JavaScript");

  private final String label;

  ExportFormat(final String label) {
    this.label = label;
  }

  @Override
  public String toString() {
    return label;
  }
}
