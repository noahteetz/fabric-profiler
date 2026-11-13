package dev.fabricprofiler;

import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import dev.fabricprofiler.metrics.MetricsStore;
import dev.fabricprofiler.metrics.Section;
import dev.fabricprofiler.metrics.SystemStats;
import dev.fabricprofiler.metrics.TickProfiler;
import dev.fabricprofiler.web.WebServer;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;

public final class FabricProfiler implements ModInitializer {
    public static final String MOD_ID = "fabricprofiler";
    public static final Logger LOGGER = LoggerFactory.getLogger("Fabric Profiler");

    private static final long SAVE_INTERVAL_MS = 10 * 60_000L;

    private ProfilerConfig config;
    private MetricsStore store;
    private SystemStats system;
    private WebServer web;
    private Path historyFile;
    private long startedAt;
    private long lastSave;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(this::onStopping);
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            MetricsStore s = store;
            if (s == null) return;
            s.chunkLoads.incrementAndGet();
            if (generated) s.chunkGens.incrementAndGet();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (store != null && config.persistHistory && System.currentTimeMillis() - lastSave > SAVE_INTERVAL_MS) {
                lastSave = System.currentTimeMillis();
                MetricsStore s = store;
                Thread.ofVirtual().name("fabric-profiler-save").start(() -> s.save(historyFile));
            }
        });
    }

    private void onStarted(MinecraftServer server) {
        Path gameDir = FabricLoader.getInstance().getGameDir();
        config = ProfilerConfig.load(FabricLoader.getInstance().getConfigDir().resolve("fabric-profiler.properties"));
        historyFile = gameDir.resolve("fabric-profiler").resolve("history.json.gz");
        startedAt = System.currentTimeMillis();
        lastSave = startedAt;

        system = new SystemStats(Thread.currentThread());
        system.start();
        store = new MetricsStore(config.historyHours, config.showPlayerNames, system);
        if (config.persistHistory) store.load(historyFile);
        TickProfiler.start(Thread.currentThread(), store, config.spikeThresholdMs);

        if (config.webEnabled) {
            web = new WebServer(config, store, () -> info(server));
            try {
                web.start();
                LOGGER.info("Dashboard running on http://{}:{}/", config.bindAddress, config.port);
            } catch (Exception e) {
                LOGGER.error("Could not start the dashboard on {}:{} (port already in use?). Change 'port' in config/fabric-profiler.properties.",
                        config.bindAddress, config.port, e);
                web = null;
            }
        }
    }

    private void onStopping(MinecraftServer server) {
        TickProfiler.stop();
        if (system != null) {
            system.stop();
            system = null;
        }
        if (web != null) {
            web.stop();
            web = null;
        }
        if (store != null && config.persistHistory) store.save(historyFile);
        store = null;
    }

    private JsonObject info(MinecraftServer server) {
        JsonObject o = new JsonObject();
        String name = config.serverName.isEmpty() ? server.getMotd() : config.serverName;
        o.addProperty("name", name == null ? "Minecraft Server" : name);
        o.addProperty("minecraftVersion", SharedConstants.getCurrentVersion().name());
        o.addProperty("modVersion", FabricLoader.getInstance().getModContainer(MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
        o.addProperty("startedAt", startedAt);
        o.addProperty("tickRate", server.tickRateManager().tickrate());
        o.addProperty("viewDistance", server.getPlayerList().getViewDistance());
        o.addProperty("simulationDistance", server.getPlayerList().getSimulationDistance());
        o.addProperty("maxPlayers", server.getPlayerList().getMaxPlayers());
        o.addProperty("historyHours", config.historyHours);
        o.addProperty("spikeThresholdMs", config.spikeThresholdMs);
        o.addProperty("showPlayerNames", config.showPlayerNames);
        o.addProperty("cores", store.system().cores());
        o.addProperty("pauseWhenEmptySeconds", ((dev.fabricprofiler.mixin.MinecraftServerAccessor) server).fabricprofiler$pauseWhenEmptySeconds());
        o.addProperty("systemMemoryMb", store.system().totalSystemMemory() / 1048576);
        JsonArray sections = new JsonArray();
        for (Section s : Section.VALUES) {
            JsonObject j = new JsonObject();
            j.addProperty("key", s.key);
            j.addProperty("label", s.label);
            sections.add(j);
        }
        o.add("sections", sections);
        return o;
    }
}
