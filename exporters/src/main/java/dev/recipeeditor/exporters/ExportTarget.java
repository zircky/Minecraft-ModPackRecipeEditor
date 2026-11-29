package dev.recipeeditor.exporters;

import java.util.Objects;

/** Empty fields inherit the selected format's defaults. The filename can contain supported template variables. */
public record ExportTarget(String folder, String fileName) {
    public ExportTarget {
        Objects.requireNonNull(folder);
        Objects.requireNonNull(fileName);
    }

    public ExportTarget() {
        this("", "");
    }

    ExportTarget over(final ExportTarget defaults) {
        return new ExportTarget(folder.isEmpty() ? defaults.folder() : folder,
            fileName.isEmpty() ? defaults.fileName() : fileName);
    }
}
