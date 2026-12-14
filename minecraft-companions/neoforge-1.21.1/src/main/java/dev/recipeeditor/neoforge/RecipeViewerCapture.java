package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.ViewerProgress;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

@EventBusSubscriber(modid = "mre_companion", value = Dist.CLIENT)
final class RecipeViewerCapture {
  // Leave room in the protocol dataset for diagnostics and omitted IDs.
  static final long MAX_VIEW_BYTES = ProtocolCodec.MAX_DATASET_BYTES - 8L * 1024 * 1024;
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
  record Result(Map<String, Set<RecipeViewSlots>> recipes, List<String> diagnostics, List<String> omissions) {
    static final Result EMPTY = new Result(Map.of(), List.of(), List.of());
  }

  private static final Map<RecipeViewSlots.Source, Supplier<Stream<Candidate>>> sources = new ConcurrentHashMap<>();
  private static final java.util.concurrent.Executor WORKER =
      Executors.newSingleThreadExecutor(Thread.ofVirtual().name("mre-viewer-snapshot").factory());
  private static final Queue<Job> RENDER_JOBS = new java.util.concurrent.ConcurrentLinkedQueue<>();
  private static final int NORMAL_FRAME_BUDGET_MS = 10;
  private static final int MAX_FRAME_BUDGET_MS = 80;

  @SubscribeEvent
  static void renderFrame(final RenderFrameEvent.Pre event) {
    final var job = RENDER_JOBS.poll();
    if (job != null) job.runFrame();
  }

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
    client.execute(() -> new Job(client, query, viewers, result).queueFrame());
    return result;
  }

  private static final class Job {
    private final Minecraft client;
    private final Object level;
    private final Query query;
    private final Iterator<Map.Entry<RecipeViewSlots.Source, Supplier<Stream<Candidate>>>> viewers;
    private final CompletableFuture<Result> result;
    private final Map<String, Set<RecipeViewSlots>> recipes = new HashMap<>();
    private final Queue<String> omissions = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final Map<String, Integer> counts = new java.util.concurrent.ConcurrentSkipListMap<>();
    private final Map<String, CategoryTiming> jeiTimings = new TreeMap<>();
    private Iterator<Candidate> entries = Collections.emptyIterator();
    private RecipeViewSlots.Source source;
    private long bytes;
    private long total, processed, reportAt;
    private long viewerStarted;
    private int fps = -1, minBudget = MAX_FRAME_BUDGET_MS, maxBudget;
    private long clientSlices, clientWorkNanos, clientWaitNanos;
    private long queuedAt, activeFrames, backgroundFrames, activeFps, backgroundFps, tickNanos, workerNanos;
    private long deferredFrames, maxSliceNanos;
    private int peakWorkerBatches;
    private final long[] activeWait = new long[6], backgroundWait = new long[6];
    private final java.util.concurrent.atomic.AtomicInteger batches = new java.util.concurrent.atomic.AtomicInteger();
    private List<RecipeViewSlots> rows = new ArrayList<>();
    private long nextTimingReport = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

    Job(final Minecraft client, final Query query,
        final Map<RecipeViewSlots.Source, Supplier<Stream<Candidate>>> viewers, final CompletableFuture<Result> result) {
      this.client = client;
      level = client.level;
      this.query = query;
      this.viewers = viewers.entrySet().iterator();
      this.result = result;
    }

    void runFrame() {
      if (stopped()) return;
      if (batches.get() >= 8) {
        deferredFrames++;
        RENDER_JOBS.add(this);
        return;
      }
      final long started = System.nanoTime();
      clientSlices++;
      final long wait = started - queuedAt;
      clientWaitNanos += wait;
      fps = client.getFps();
      final boolean active = client.isWindowActive();
      if (active) {
        activeFrames++;
        activeFps += fps;
      } else {
        backgroundFrames++;
        backgroundFps += fps;
      }
      final long ms = TimeUnit.NANOSECONDS.toMillis(wait);
      (active ? activeWait : backgroundWait)[ms < 17 ? 0 : ms < 34 ? 1 : ms < 100 ? 2 : ms < 250 ? 3 : ms < 1000 ? 4 : 5]++;
      final var server = client.getSingleplayerServer();
      if (server != null) tickNanos += server.getAverageTickTimeNanos();
      runSlice(started);
    }

    private void runSlice(final long started) {
      // At low FPS, a fixed 10 ms permits almost no work per wall-clock second.
      // Use at most 8% of the reported frame duration, capped at 80 ms.
      final int budget = fps > 0 && fps < 10
          ? Math.clamp(80 / fps, NORMAL_FRAME_BUDGET_MS, MAX_FRAME_BUDGET_MS) : NORMAL_FRAME_BUDGET_MS;
      minBudget = Math.min(minBudget, budget);
      maxBudget = Math.max(maxBudget, budget);
      final long deadline = started + TimeUnit.MILLISECONDS.toNanos(budget);
      while (System.nanoTime() < deadline) {
        try {
          if (entries.hasNext()) {
            add(entries.next());
            processed++;
          } else if (viewers.hasNext()) {
            final var viewer = viewers.next();
            source = viewer.getKey();
            count("available");
            viewerStarted = System.nanoTime();
            final var candidates = viewer.getValue().get().spliterator();
            entries = Spliterators.iterator(candidates);
            total = candidates.getExactSizeIfKnown();
            processed = 0;
            reportAt = 0;
            if (source == RecipeViewSlots.Source.emi) {
              // The baked list is acquired on the client thread. Its data getters do not build GUI layouts.
              flush();
              recordSlice(started);
              WORKER.execute(this::scanEmi);
              return;
            }
          } else {
            flush();
            recordSlice(started);
            WORKER.execute(this::finish);
            return;
          }
        } catch (RuntimeException | LinkageError unavailable) {
          count("viewer unavailable during collection");
          omit(source, "<category enumeration>", "<unknown>", failureReason(unavailable));
          entries = Collections.emptyIterator();
        }
      }
      report();
      flush();
      recordSlice(started);
      queueFrame();
    }

    private void recordSlice(final long started) {
      final long elapsed = System.nanoTime() - started;
      clientWorkNanos += elapsed;
      maxSliceNanos = Math.max(maxSliceNanos, elapsed);
    }

    private void scanEmi() {
      try {
        while (entries.hasNext()) {
          if (stopped()) return;
          add(entries.next());
          if (!rows.isEmpty()) encode(rows.removeLast());
          processed++;
          report();
        }
      } catch (RuntimeException | LinkageError unavailable) {
        count("viewer unavailable during collection");
        omit(source, "<category enumeration>", "<unknown>", failureReason(unavailable));
      }
      if (stopped()) return;
      entries = Collections.emptyIterator();
      if (viewers.hasNext()) queueFrame();
      else finish();
    }

    private void queueFrame() {
      queuedAt = System.nanoTime();
      RENDER_JOBS.add(this);
    }

    private void flush() {
      if (rows.isEmpty()) return;
      final var batch = rows;
      rows = new ArrayList<>();
      peakWorkerBatches = Math.max(peakWorkerBatches, batches.incrementAndGet());
      WORKER.execute(() -> {
        final long start = System.nanoTime();
        try {
          if (!stopped()) batch.forEach(this::encode);
        } finally {
          workerNanos += System.nanoTime() - start;
          batches.decrementAndGet();
        }
      });
    }

    private boolean stopped() {
      if (!result.isDone() && !query.cancelled().getAsBoolean() && level != null && client.level == level) return false;
      result.complete(Result.EMPTY);
      return true;
    }

    private void report() {
      final long now = System.nanoTime();
      if (now < reportAt) return;
      final long eta = ViewerProgress.estimateSeconds(processed, total, now - viewerStarted);
      final String stage = source + " recipe viewer slots: " + processed + (total < 0 ? " entries" : " / " + total);
      query.progress().accept(new ViewerProgress.Update(stage, fps, eta).encode());
      reportAt = now + TimeUnit.MILLISECONDS.toNanos(500);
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

    private void finish() {
      final var notes = new ArrayList<>(counts.entrySet().stream()
          .map(e -> RecipeViewSlots.CAPABILITY + " " + e.getKey() + " = " + e.getValue()).toList());
      notes.addAll(jeiTimingSummary());
      notes.add("Viewer client slices=" + clientSlices + " work=" + TimeUnit.NANOSECONDS.toMillis(clientWorkNanos)
          + "ms waiting for client executor=" + TimeUnit.NANOSECONDS.toMillis(clientWaitNanos) + "ms");
      notes.add("Viewer frame wait (ms <17/<34/<100/<250/<1000/1000+) active=" + Arrays.toString(activeWait)
          + " background=" + Arrays.toString(backgroundWait) + " frames=" + activeFrames + "/" + backgroundFrames
          + " mean FPS active/background=" + activeFps / Math.max(1, activeFrames) + "/"
          + backgroundFps / Math.max(1, backgroundFrames) + " mean server tick ms="
          + TimeUnit.NANOSECONDS.toMillis(tickNanos / Math.max(1, clientSlices))
          + " encode worker ms=" + TimeUnit.NANOSECONDS.toMillis(workerNanos));
      notes.add("Viewer frame budget=" + minBudget + "–" + maxBudget
          + "ms max slice=" + TimeUnit.NANOSECONDS.toMillis(maxSliceNanos) + "ms peak worker batches="
          + peakWorkerBatches + " frames deferred by worker=" + deferredFrames);
      result.complete(new Result(recipes, notes, List.copyOf(omissions)));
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
        rows.add(new RecipeViewSlots(source, candidate.category(), candidate.id(), slots));
      } catch (RuntimeException | LinkageError unavailable) {
        count("slots unavailable");
        final String reason = failureReason(unavailable);
        count("slot capture failure in " + candidate.category() + " (" + unavailable.getClass().getSimpleName() + ")");
        omit(source, candidate.category(), candidate.id(), reason);
      }
    }

    private void encode(final RecipeViewSlots row) {
      try {
        final var previous = recipes.get(row.recipeId());
        if (previous != null && previous.contains(row)) {
          count(row.source(), "duplicate observation");
          return;
        }
        final int size = ProtocolCodec.GSON.toJson(row)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        final long wireSize = size + Integer.BYTES;
        // RecordTransfer already fragments records across protocol frames without splitting slot variants.
        if (size > ProtocolCodec.MAX_RECORD_BYTES || bytes + wireSize > query.maxBytes()) {
          count(row.source(), "size limit");
          final String limit = size > ProtocolCodec.MAX_RECORD_BYTES
              ? "record limit " + ProtocolCodec.MAX_RECORD_BYTES : "dataset limit " + query.maxBytes()
                  + ", already queued " + bytes;
          omit(row.source(), row.categoryId(), row.recipeId(), size + " bytes, " + limit);
          return;
        }
        recipes.computeIfAbsent(row.recipeId(), ignored -> new LinkedHashSet<>()).add(row);
        bytes += wireSize;
        count(row.source(), "linked");
        if (row.slots().stream().anyMatch(RecipeViewSlots.Slot::hasTruncatedVariants))
          count(row.source(), "observations with truncated variants");
      } catch (RuntimeException | LinkageError unavailable) {
        count(row.source(), "slots unavailable");
        omit(row.source(), row.categoryId(), row.recipeId(), failureReason(unavailable));
      }
    }

    private void omit(final RecipeViewSlots.Source viewer, final String category, final String id, final String reason) {
      omissions.add(viewer + " | " + category + " | " + id + " | " + reason);
    }

    private static String failureReason(final Throwable failure) {
      final var cause = failure.getCause() == null ? failure : failure.getCause();
      final String message = cause.getMessage();
      return cause.getClass().getSimpleName() + (message == null ? "" : ": "
          + message.substring(0, Math.min(256, message.length())).replace('\n', ' ').replace('\r', ' '));
    }

    private void count(final RecipeViewSlots.Source viewer, final String event) {
      counts.merge(viewer + " " + event, 1, Integer::sum);
    }
  }
}
