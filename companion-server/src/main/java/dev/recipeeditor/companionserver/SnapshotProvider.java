package dev.recipeeditor.companionserver;
import dev.recipeeditor.companionprotocol.RuntimeData;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;
public interface SnapshotProvider {
    CompletableFuture<RuntimeData.Snapshot> capture(String sessionId, BooleanSupplier cancelled, Consumer<String> progress);
    default boolean supportsGregTechRefresh() { return false; }
    default CompletableFuture<RuntimeData.Snapshot> captureGregTech(String sessionId, BooleanSupplier cancelled,
            Consumer<String> progress) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Scoped GTCEu refresh unavailable"));
    }
    long generation();
    boolean ready();
}
