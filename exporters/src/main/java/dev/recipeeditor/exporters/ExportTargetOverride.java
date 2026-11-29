package dev.recipeeditor.exporters;

import java.util.Objects;

public record ExportTargetOverride(ExportFormat format, ExportTarget target) {
    public ExportTargetOverride {
        Objects.requireNonNull(format);
        Objects.requireNonNull(target);
    }
}
