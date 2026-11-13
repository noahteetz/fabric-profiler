package dev.fabricprofiler;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** config/fabric-profiler.properties. Missing keys are filled in with defaults and written back. */
public final class ProfilerConfig {
    public boolean webEnabled = true;
    public int port = 8765;
    public String bindAddress = "0.0.0.0";
    public String accessToken = "";
    public String serverName = "";
    public int historyHours = 48;
    public boolean showPlayerNames = false;
    public double spikeThresholdMs = 50;
    public int rateLimitPerSecond = 20;
    public boolean trustProxyHeaders = false;
    public boolean persistHistory = true;

    public static ProfilerConfig load(Path file) {
        ProfilerConfig c = new ProfilerConfig();
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException e) {
                FabricProfiler.LOGGER.warn("Could not read {}, using defaults", file, e);
            }
        }
        c.webEnabled = bool(p, "web-enabled", c.webEnabled);
        c.port = clamp(integer(p, "port", c.port), 1, 65535);
        c.bindAddress = string(p, "bind-address", c.bindAddress);
        c.accessToken = string(p, "access-token", c.accessToken);
        c.serverName = string(p, "server-name", c.serverName);
        c.historyHours = clamp(integer(p, "history-hours", c.historyHours), 1, 24 * 31);
        c.showPlayerNames = bool(p, "show-player-names", c.showPlayerNames);
        c.spikeThresholdMs = Math.max(1, dbl(p, "spike-threshold-ms", c.spikeThresholdMs));
        c.rateLimitPerSecond = clamp(integer(p, "rate-limit-per-second", c.rateLimitPerSecond), 1, 10_000);
        c.trustProxyHeaders = bool(p, "trust-proxy-headers", c.trustProxyHeaders);
        c.persistHistory = bool(p, "persist-history", c.persistHistory);
        c.save(file);
        return c;
    }

    private void save(Path file) {
        String text = """
                # Fabric Profiler
                # Changes take effect after a server restart.

                # Serve the web dashboard
                web-enabled=%s
                # Port of the dashboard (http://<server-ip>:<port>)
                port=%d
                # 0.0.0.0 = reachable from the network, 127.0.0.1 = this machine only (e.g. behind a reverse proxy)
                bind-address=%s
                # Optional password for the dashboard. Empty = public.
                access-token=%s
                # Name shown in the dashboard header. Empty = the server MOTD.
                server-name=%s

                # How many hours of per-minute history to keep (the last hour is also kept per second)
                history-hours=%d
                # Keep the per-minute history across restarts (stored in fabric-profiler/history.json.gz)
                persist-history=%s
                # Ticks longer than this (ms) are recorded as lag spikes with a full breakdown
                spike-threshold-ms=%s

                # Show player names and positions (chunk) in the dashboard. false = only the count.
                show-player-names=%s

                # Max API requests per second per IP
                rate-limit-per-second=%d
                # Use the X-Forwarded-For header for the client IP. Only enable behind your own reverse proxy.
                trust-proxy-headers=%s
                """.formatted(webEnabled, port, bindAddress, accessToken, serverName, historyHours, persistHistory,
                trimDouble(spikeThresholdMs), showPlayerNames, rateLimitPerSecond, trustProxyHeaders);
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                w.write(text);
            }
        } catch (IOException e) {
            FabricProfiler.LOGGER.warn("Could not write {}", file, e);
        }
    }

    private static String trimDouble(double d) {
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
    }

    private static String string(Properties p, String key, String def) {
        String v = p.getProperty(key);
        return v == null ? def : v.trim();
    }

    private static boolean bool(Properties p, String key, boolean def) {
        String v = p.getProperty(key);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }

    private static int integer(Properties p, String key, int def) {
        try {
            String v = p.getProperty(key);
            return v == null ? def : Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static double dbl(Properties p, String key, double def) {
        try {
            String v = p.getProperty(key);
            return v == null ? def : Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
