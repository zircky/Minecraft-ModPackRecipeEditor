package dev.recipeeditor.integrations.gregtech;

/**
 * A typed condition discriminator with its complete, version-specific representation retained.
 */
public record GregTechCondition(String type, String rawJson) {
}
