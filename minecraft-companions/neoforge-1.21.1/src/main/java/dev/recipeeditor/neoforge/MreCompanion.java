package dev.recipeeditor.neoforge;

import com.mojang.logging.LogUtils;
import dev.recipeeditor.companionserver.ReadOnlyCompanionServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@Mod("mre_companion")
public final class MreCompanion {
    private final NeoForgeSnapshotProvider snapshots = new NeoForgeSnapshotProvider();

    public MreCompanion(final IEventBus modBus) {
        modBus.addListener(this::setup);
        NeoForge.EVENT_BUS.addListener(this::start);
        NeoForge.EVENT_BUS.addListener(this::stop);
        NeoForge.EVENT_BUS.addListener(this::reload);
    }

    private void setup(final FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            ReadOnlyCompanionServer transport = null;
            try {
                snapshots.resolveBuildIdentity();
                transport = new ReadOnlyCompanionServer(snapshots, ClientRuntimeBridge.previews());
                transport.credentials().save(FMLPaths.CONFIGDIR.get().resolve("mre_companion/session.json"));
                transport.start();
                final var running = transport;
                Runtime.getRuntime().addShutdownHook(new Thread(running::close, "mre-neoforge-shutdown"));
                LogUtils.getLogger().info("MRE Companion listening on localhost port {}", running.credentials().port());
            } catch (Exception failure) {
                if (transport != null) transport.close();
                LogUtils.getLogger().error("MRE Companion transport unavailable", failure);
            }
        });
    }

    private void start(final ServerStartedEvent event) { snapshots.start(event.getServer()); }
    private void stop(final ServerStoppingEvent event) { snapshots.stop(); }
    private void reload(final OnDatapackSyncEvent event) { if (event.getPlayer() == null) snapshots.invalidate(); }
}
