package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import net.minecraft.client.Minecraft;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

final class RecipeViewerCapture {
  record Candidate(String category, String id, Supplier<List<RecipeViewSlots.Slot>> slots) {}
  record Result(Map<String, List<RecipeViewSlots>> recipes, List<String> diagnostics) {
    static final Result EMPTY = new Result(Map.of(), List.of());
  }

  private static final Map<RecipeViewSlots.Source, Supplier<Stream<Candidate>>> sources = new ConcurrentHashMap<>();

  static void register(final RecipeViewSlots.Source source, final Supplier<Stream<Candidate>> viewer) {
    sources.put(source, viewer);
  }

  static void unregister(final RecipeViewSlots.Source source) {
    sources.remove(source);
  }

  static List<String> available() {
    return sources.keySet().stream().map(Enum::name).sorted().toList();
  }

  static CompletableFuture<Result> capture(final Set<String> ids, final BooleanSupplier cancelled) {
    final var viewers = new EnumMap<RecipeViewSlots.Source, Supplier<Stream<Candidate>>>(RecipeViewSlots.Source.class);
    viewers.putAll(sources);
    if (viewers.isEmpty()) return CompletableFuture.completedFuture(Result.EMPTY);
    final var client = Minecraft.getInstance();
    final var result = new CompletableFuture<Result>();
    client.execute(() -> new Job(client, ids, cancelled, viewers, result).run());
    return result;
  }

  private static final class Job {
    private final Minecraft client;
    private final Object level;
    private final Set<String> ids;
    private final BooleanSupplier cancelled;
    private final Iterator<Map.Entry<RecipeViewSlots.Source, Supplier<Stream<Candidate>>>> viewers;
    private final CompletableFuture<Result> result;
    private final Map<String, List<RecipeViewSlots>> recipes = new HashMap<>();
    private final Map<String, Integer> counts = new TreeMap<>();
    private Iterator<Candidate> entries = Collections.emptyIterator();
    private RecipeViewSlots.Source source;
    private long bytes;

    Job(final Minecraft client, final Set<String> ids, final BooleanSupplier cancelled,
        final Map<RecipeViewSlots.Source, Supplier<Stream<Candidate>>> viewers, final CompletableFuture<Result> result) {
      this.client = client;
      level = client.level;
      this.ids = ids;
      this.cancelled = cancelled;
      this.viewers = viewers.entrySet().iterator();
      this.result = result;
    }

    void run() {
      if (cancelled.getAsBoolean() || level == null || client.level != level) {
        result.complete(Result.EMPTY);
        return;
      }
      // Cheap unbacked display entries can be skipped in bulk, even at a low client frame rate.
      final long deadline = System.nanoTime() + 8_000_000;
      for (int i = 0; i < 1024 && System.nanoTime() < deadline; i++) {
        try {
          if (entries.hasNext()) {
            add(entries.next());
          } else if (viewers.hasNext()) {
            final var viewer = viewers.next();
            source = viewer.getKey();
            count("available");
            entries = viewer.getValue().get().iterator();
          } else {
            result.complete(new Result(recipes, counts.entrySet().stream()
                .map(e -> RecipeViewSlots.CAPABILITY + " " + e.getKey() + " = " + e.getValue()).toList()));
            return;
          }
        } catch (RuntimeException | LinkageError unavailable) {
          count("viewer unavailable during collection");
          entries = Collections.emptyIterator();
        }
      }
      CompletableFuture.delayedExecutor(25, TimeUnit.MILLISECONDS).execute(() -> client.execute(this::run));
    }

    private void count(final String event) { counts.merge(source + " " + event, 1, Integer::sum); }

    private void add(final Candidate candidate) {
      if (candidate.id() == null) {
        count("no Recipe ID in " + candidate.category());
        return;
      }
      if (!ids.contains(candidate.id())) {
        count("Recipe ID absent from snapshot in " + candidate.category());
        return;
      }
      try {
        final var slots = candidate.slots().get();
        if (slots.isEmpty()) {
          count("no normalized slots");
          return;
        }
        final var row = new RecipeViewSlots(source, candidate.category(), candidate.id(), slots);
        final int size = dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(row)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        final var previous = recipes.get(candidate.id());
        if (size > 64 * 1024 || bytes + size > 32L * 1024 * 1024 || previous != null && previous.size() >= 8) {
          count("size limit");
          return;
        }
        recipes.computeIfAbsent(candidate.id(), ignored -> new ArrayList<>()).add(row);
        bytes += size;
        count("linked");
      } catch (RuntimeException | LinkageError unavailable) {
        count("slots unavailable");
      }
    }
  }
}
