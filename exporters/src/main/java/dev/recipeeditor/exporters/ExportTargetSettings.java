package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import java.util.Map;
import java.util.Objects;

public record ExportTargetSettings(ExportTarget kubeJs, ExportTarget dataJson, ExportTarget datapack, ExportTarget craftTweaker,
                                   String namespace, Map<ResourceLocation, ExportTargetOverride> overrides) {
    public ExportTargetSettings {
        Objects.requireNonNull(kubeJs);
        Objects.requireNonNull(dataJson);
        Objects.requireNonNull(datapack);
        Objects.requireNonNull(craftTweaker);
        Objects.requireNonNull(namespace);
        if (!namespace.isEmpty()) ResourceLocation.parse(namespace + ":recipe");
        overrides = Map.copyOf(overrides);
        if (overrides.size() > 10000) throw new IllegalArgumentException("Too many export target overrides");
    }

    public ExportTargetSettings() {
        this(new ExportTarget(), new ExportTarget(), new ExportTarget(), new ExportTarget(), "", Map.of());
    }

    public ExportTarget target(final ExportFormat format, final boolean json) {
        return switch (format) {
            case KUBEJS -> json ? dataJson : kubeJs;
            case KUBEJS_JSON -> dataJson;
            case KUBEJS_JAVASCRIPT -> kubeJs;
            case DATAPACK -> datapack;
            case CRAFTTWEAKER -> craftTweaker;
            default -> new ExportTarget();
        };
    }
}
