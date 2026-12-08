package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import net.minecraft.client.Minecraft;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

final class RecipeViewerCapture {
  static final long MAX_VIEW_BYTES = 64L * 1024 * 1024;
  static final int MAX_ROW_BYTES = 64 * 1024;
  static final int MAX_VIEWS_PER_RECIPE = 8;
  record Query(Set<String> ids, long maxBytes, BooleanSupplier cancelled, Consumer<String> progress) {}
  interface SlotCapture {
    List<RecipeViewSlots.Slot> get(java.util.function.LongConsumer layoutTiming);
  }

  record Candidate(String category, String id, SlotCapture slots, long registryNameNanos, long holderNanos) {
    Candidate(final String category, final String id, final Supplier<List<RecipeViewSlots.Slot>> slots) {
      this(category, id, ignored -> slots.get(), 0, 0);
    }
  }

  private static final class CategoryTiming {
    private int entries, layouts;
    private long registryNameNanos, holderNanos, layoutNanos, slotCaptureNanos;

    private long measuredNanos() {
      return registryNameNanos + holderNanos + slotCaptureNanos;
    }

    private String describe(final String category) {
      return "%s: rows=%d layouts=%d registryName=%dms holderId=%dms layout=%dms slots=%dms".formatted(
          category, entries, layouts, TimeUnit.NANOSECONDS.toMillis(registryNameNanos),
          TimeUnit.NANOSECONDS.toMillis(holderNanos), TimeUnit.NANOSECONDS.toMillis(layoutNanos),
          TimeUnit.NANOSECONDS.toMillis(slotCaptureNanos - layoutNanos));
    }
  }
  record Result(Map<String, List<RecipeViewSlots>> recipes, List<String> diagnostics) {
    static final Result EMPTY = new Result(Map.of(), List.of());
  }

  private static final Map<RecipeViewSlots.Source, Supplier<Stream<Candidate>>> sources = new ConcurrentHashMap<>();
  private static final java.util.concurrent.Executor EMI_WORKER =
      Executors.newSingleThreadExecutor(Thread.ofVirtual().name("mre-emi-snapshot").factory());

  static void register(final RecipeViewSlots.Source source, final Supplier<Stream<Candidate>> viewer) {
    sources.put(source, viewer);
  }

  static void unregister(final RecipeViewSlots.Source source) {
    sources.remove(source);
  }

  static List<String> available() {
    return sources.keySet().stream().map(Enum::name).sorted().toList();
  }

  static CompletableFuture<Result> capture(final Query query) {
    final var viewers = new EnumMap<RecipeViewSlots.Source, Supplier<Stream<Candidate>>>(RecipeViewSlots.Source.class);
    viewers.putAll(sources);
    if (viewers.isEmpty()) return CompletableFuture.completedFuture(Result.EMPTY);
    final var client = Minecraft.getInstance();
    final var result = new CompletableFuture<Result>();
    final long queued = System.nanoTime();
    client.execute(() -> new Job(client, query, viewers, result).run(queued));
    return result;
  }

  private static final class Job {
    private final Minecraft client;
    private final Object level;
    private final Query query;
    private final Iterator<Map.Entry<RecipeViewSlots.Source, Supplier<Stream<Candidate>>>> viewers;
    private final CompletableFuture<Result> result;
    private final Map<String, List<RecipeViewSlots>> recipes = new HashMap<>();
    private final Map<String, Integer> counts = new TreeMap<>();
    private final Map<String, CategoryTiming> jeiTimings = new TreeMap<>();
    private Iterator<Candidate> entries = Collections.emptyIterator();
    private RecipeViewSlots.Source source;
    private long bytes;
    private long total, processed, reportAt;
    private long clientSlices, clientWorkNanos, clientWaitNanos;
    private long nextTimingReport = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

    Job(final Minecraft client, final Query query,
        final Map<RecipeViewSlots.Source, Supplier<Stream<Candidate>>> viewers, final CompletableFuture<Result> result) {
      this.client = client;
      level = client.level;
      this.query = query;
      this.viewers = viewers.entrySet().iterator();
      this.result = result;
    }

    void run(final long queued) {
      if (stopped()) return;
      final long started = System.nanoTime();
      clientSlices++;
      clientWaitNanos += started - queued;
      try {
        runSlice(started);
      } finally {
        clientWorkNanos += System.nanoTime() - started;
      }
    }

    private void runSlice(final long started) {
      // Cheap unbacked display entries can be skipped in bulk, even at a low client frame rate.
      final long deadline = started + 12_000_000;
      for (int i = 0; i < 2048 && System.nanoTime() < deadline; i++) {
        try {
          if (entries.hasNext()) {
            add(entries.next());
            processed++;
          } else if (viewers.hasNext()) {
            final var viewer = viewers.next();
            source = viewer.getKey();
            count("available");
            final var candidates = viewer.getValue().get().spliterator();
            entries = Spliterators.iterator(candidates);
            total = candidates.getExactSizeIfKnown();
            processed = 0;
            reportAt = 0;
            if (source == RecipeViewSlots.Source.emi) {
              // The baked list is acquired on the client thread. Its data getters do not build GUI layouts.
              EMI_WORKER.execute(this::scanEmi);
              return;
            }
          } else {
            finish(System.nanoTime() - started);
            return;
          }
        } catch (RuntimeException | LinkageError unavailable) {
          count("viewer unavailable during collection");
          entries = Collections.emptyIterator();
        }
      }
      report();
      // Keep one queued slice at a time and yield outside the client executor between slices.
      CompletableFuture.delayedExecutor(2, TimeUnit.MILLISECONDS).execute(this::queueClient);
    }

    private void scanEmi() {
      try {
        while (entries.hasNext()) {
          if (stopped()) return;
          add(entries.next());
          processed++;
          report();
        }
      } catch (RuntimeException | LinkageError unavailable) {
        count("viewer unavailable during collection");
      }
      if (stopped()) return;
      entries = Collections.emptyIterator();
      if (viewers.hasNext()) queueClient();
      else finish(0);
    }

    private void queueClient() {
      final long queued = System.nanoTime();
      client.execute(() -> run(queued));
    }

    private boolean stopped() {
      if (!result.isDone() && !query.cancelled().getAsBoolean() && level != null && client.level == level) return false;
      result.complete(Result.EMPTY);
      return true;
    }

    private void report() {
      if (System.nanoTime() < reportAt) return;
      query.progress().accept(source + " recipe viewer slots: " + processed + (total < 0 ? " entries" : " / " + total));
      reportAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
      if (source == RecipeViewSlots.Source.jei && reportAt >= nextTimingReport) {
        nextTimingReport = reportAt + TimeUnit.SECONDS.toNanos(30);
        com.mojang.logging.LogUtils.getLogger().info("JEI capture on {}: {}", Thread.currentThread().getName(), jeiTimingSummary());
      }
    }

    private List<String> jeiTimingSummary() {
      return jeiTimings.entrySet().stream()
          .sorted(Comparator.comparingLong((Map.Entry<String, CategoryTiming> row) -> row.getValue().measuredNanos()).reversed())
          .limit(10).map(row -> "JEI timing " + row.getValue().describe(row.getKey())).toList();
    }

    private void finish(final long currentSliceNanos) {
      final var notes = new ArrayList<>(counts.entrySet().stream()
          .map(e -> RecipeViewSlots.CAPABILITY + " " + e.getKey() + " = " + e.getValue()).toList());
      notes.addAll(jeiTimingSummary());
      notes.add("Viewer client slices=" + clientSlices + " work=" + TimeUnit.NANOSECONDS.toMillis(clientWorkNanos + currentSliceNanos)
          + "ms waiting for client executor=" + TimeUnit.NANOSECONDS.toMillis(clientWaitNanos) + "ms");
      result.complete(new Result(recipes, notes));
    }

    private void count(final String event) { counts.merge(source + " " + event, 1, Integer::sum); }

    private void add(final Candidate candidate) {
      final var timing = source == RecipeViewSlots.Source.jei
          ? jeiTimings.computeIfAbsent(candidate.category(), ignored -> new CategoryTiming()) : null;
      if (timing != null) {
        timing.entries++;
        timing.registryNameNanos += candidate.registryNameNanos();
        timing.holderNanos += candidate.holderNanos();
      }
      if (candidate.id() == null) {
        count("no Recipe ID in " + candidate.category());
        return;
      }
      if (!query.ids().contains(candidate.id())) {
        count("Recipe ID absent from snapshot in " + candidate.category());
        return;
      }
      try {
        final List<RecipeViewSlots.Slot> slots;
        if (timing == null) {
          slots = candidate.slots().get(ignored -> {});
        } else {
          final long beforeLayout = System.nanoTime();
          try {
            slots = candidate.slots().get(elapsed -> timing.layoutNanos += elapsed);
          } finally {
            timing.layouts++;
            timing.slotCaptureNanos += System.nanoTime() - beforeLayout;
          }
        }
        if (slots.isEmpty()) {
          count("no normalized slots");
          return;
        }
        final var row = new RecipeViewSlots(source, candidate.category(), candidate.id(), slots);
        final int size = dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(row)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        final var previous = recipes.get(candidate.id());
        final long wireSize = size + 64L; // Property name, array punctuation and framing.
        if (size > MAX_ROW_BYTES || bytes + wireSize > query.maxBytes()
            || previous != null && previous.size() >= MAX_VIEWS_PER_RECIPE) {
          count("size limit");
          return;
        }
        recipes.computeIfAbsent(candidate.id(), ignored -> new ArrayList<>()).add(row);
        bytes += wireSize;
        count("linked");
      } catch (RuntimeException | LinkageError unavailable) {
        count("slots unavailable");
        count("slot capture failure in " + candidate.category() + " (" + unavailable.getClass().getSimpleName() + ")");
      }
    }
  }
}
