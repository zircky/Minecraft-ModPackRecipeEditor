package dev.recipeeditor.neoforge;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Captures actual hover names in the active Minecraft client language. */
final class ClientLocalization {
    private final Map<String,Map<String,String>> names = new HashMap<>();
    private CompletableFuture<Map<String,Map<String,String>>> active;
    private Iterator<Runnable> jobs;
    private String language;

    CompletableFuture<Map<String,Map<String,String>>> capture() {
        final var client = Minecraft.getInstance();
        final var result = new CompletableFuture<Map<String,Map<String,String>>>();
        client.execute(() -> {
            if (active != null) {
                active.whenComplete((value, error) -> {
                    if (error == null) result.complete(value);
                    else result.completeExceptionally(error);
                });
                return;
            }
            language = client.getLanguageManager().getSelected();
            final var work = new ArrayList<Runnable>();
            BuiltInRegistries.ITEM.forEach(value -> work.add(() -> add("ITEM:" + BuiltInRegistries.ITEM.getKey(value),
                    value.getDefaultInstance().getHoverName(), value.getDescriptionId())));
            BuiltInRegistries.BLOCK.forEach(value -> work.add(() -> add("BLOCK:" + BuiltInRegistries.BLOCK.getKey(value),
                    value.getName(), value.getDescriptionId())));
            BuiltInRegistries.FLUID.forEach(value -> work.add(() -> add("FLUID:" + BuiltInRegistries.FLUID.getKey(value),
                    value.getFluidType().getDescription(), "")));
            jobs = work.iterator();
            active = result;
        });
        return result;
    }

    void tick(final ClientTickEvent.Post event) {
        if (active == null) return;
        final long deadline = System.nanoTime() + 4_000_000L;
        int processed = 0;
        while (jobs.hasNext() && processed++ < 64 && System.nanoTime() < deadline) {
            try { jobs.next().run(); }
            catch (RuntimeException | LinkageError unavailable) {
                com.mojang.logging.LogUtils.getLogger().debug("Registry name unavailable", unavailable);
            }
        }
        if (!jobs.hasNext()) {
            final var result = active;
            active = null;
            jobs = null;
            if (language.equals(Minecraft.getInstance().getLanguageManager().getSelected())) result.complete(Map.copyOf(names));
            else result.completeExceptionally(new IllegalStateException("Client language changed during collection"));
            names.clear();
        }
    }

    private void add(final String id, final Component component, final String fallbackKey) {
        final String key = component.getContents() instanceof TranslatableContents translation ? translation.getKey() : fallbackKey;
        final String name = component.getString();
        if (!name.isBlank() && !name.equals(key) && !name.equals(id.substring(id.indexOf(':') + 1))) {
            names.put(id, Map.of("name." + language, name, "runtimeNameLanguage", language, "localizationKey", key));
        }
    }
}
