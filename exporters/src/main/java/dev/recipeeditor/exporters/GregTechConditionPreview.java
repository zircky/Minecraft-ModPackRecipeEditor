package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.util.Set;

public final class GregTechConditionPreview {
  public String render(final JsonNode condition, final Set<String> installedModIds) {
    final var builder = new GregTechBuilder();
    new GregTechConditionEmitter(builder).emit(JsonNodeFactory.instance.arrayNode().add(condition), installedModIds::contains);
    return builder.finish().strip();
  }

  public String renderGt8(final JsonNode condition, final Set<String> installedModIds) {
    final var builder = new GregTechBuilder();
    new GregTech8Export().emitCondition(builder, condition, installedModIds);
    return builder.finish().strip();
  }
}
