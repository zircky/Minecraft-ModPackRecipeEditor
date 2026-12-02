package dev.recipeeditor.exporters;

public record ExportProgress(String stage, double fraction, boolean applying) {
}
