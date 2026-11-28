package dev.recipeeditor.companionprotocol;

import java.util.Objects;

/** The recipe count is retained separately from the inventory preview identity. */
public record ItemStackDescriptor(String resourceId, int amount, PayloadFormat format, String payload, String minecraftVersion) {
    public enum PayloadFormat { NONE, SNBT, DATA_COMPONENTS }
    public ItemStackDescriptor {
        RuntimeData.location(resourceId);
        Objects.requireNonNull(format);
        Objects.requireNonNull(payload);
        Objects.requireNonNull(minecraftVersion);
        if(amount<1||payload.length()>8192||(format==PayloadFormat.NONE)!=payload.isEmpty())
            throw new IllegalArgumentException("Invalid bounded ItemStack descriptor");
    }
    public ItemPreviewRequest preview(final int size) {
        return switch(format) {
            case NONE -> new ItemPreviewRequest(resourceId,size);
            case SNBT -> new ItemPreviewRequest(resourceId,size,"nbt",payload);
            case DATA_COMPONENTS -> throw new IllegalArgumentException("Current Companion transport does not render Data Components");
        };
    }
}
