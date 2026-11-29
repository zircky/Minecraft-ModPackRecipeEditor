package dev.recipeeditor.companionclient;

import java.io.IOException;

public final class PreviewBatchException extends IOException {
    public enum Kind { CLIENT_UNAVAILABLE, CONNECTION_LOST, TIMEOUT, RENDERER_UNAVAILABLE, PROTOCOL }

    private final Kind kind;

    public PreviewBatchException(final Kind kind, final String message) {
        this(kind, message, null);
    }

    public PreviewBatchException(final Kind kind, final String message, final Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() { return kind; }
    public boolean canResume() { return kind != Kind.PROTOCOL; }
}
