package dev.fabricprofiler.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;

import com.google.gson.JsonElement;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import dev.fabricprofiler.FabricProfiler;
import dev.fabricprofiler.ProfilerConfig;
import dev.fabricprofiler.metrics.MetricsStore;

/**
 * Small read-only HTTP server built on the JDK's own HttpServer: serves the React dashboard
 * from the jar (/web) and the JSON API under /api. Runs on its own daemon threads, never on
 * the server thread.
 */
public final class WebServer {
    private static final long MAX_RANGE_SECONDS = 31L * 24 * 3600;

    private final ProfilerConfig config;
    private final MetricsStore store;
    private final Supplier<JsonElement> info;
    private final RateLimiter rateLimiter;
    private final Map<String, byte[]> staticCache = new ConcurrentHashMap<>();
    private HttpServer server;
    private ExecutorService executor;

    public WebServer(ProfilerConfig config, MetricsStore store, Supplier<JsonElement> info) {
        this.config = config;
        this.store = store;
        this.info = info;
        this.rateLimiter = new RateLimiter(config.rateLimitPerSecond);
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(config.bindAddress, config.port), 64);
        AtomicInteger n = new AtomicInteger();
        executor = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "fabric-profiler-web-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    public void stop() {
        if (server != null) server.stop(0);
        if (executor != null) executor.shutdownNow();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            if (!method.equals("GET") && !method.equals("HEAD")) {
                send(ex, 405, "text/plain; charset=utf-8", bytes("Method not allowed"), false);
                return;
            }
            URI uri = ex.getRequestURI();
            String path = uri.getPath();
            if (path.startsWith("/api/")) {
                if (!rateLimiter.allow(clientIp(ex))) {
                    ex.getResponseHeaders().set("Retry-After", "1");
                    sendJson(ex, 429, "{\"error\":\"rate limited\"}");
                    return;
                }
                handleApi(ex, path.substring(5), query(uri.getRawQuery()));
            } else {
                handleStatic(ex, path);
            }
        } catch (Exception e) {
            FabricProfiler.LOGGER.debug("Dashboard request failed", e);
            try {
                send(ex, 500, "text/plain; charset=utf-8", bytes("Internal error"), false);
            } catch (IOException ignored) {
                // response already started or client gone
            }
        }
    }

    // ------------------------------------------------------------------ API

    private void handleApi(HttpExchange ex, String endpoint, Map<String, String> q) throws IOException {
        if (!authorized(ex, q)) {
            sendJson(ex, 401, "{\"error\":\"token required\"}");
            return;
        }
        long now = System.currentTimeMillis();
        String body = switch (endpoint) {
            case "info" -> info.get().toString();
            case "live" -> store.liveJson().toString();
            case "history" -> {
                long range = clamp(parseLong(q.get("range"), 900), 60, MAX_RANGE_SECONDS);
                long since = parseLong(q.get("since"), 0);
                yield store.historyJson(range, since).toString();
            }
            case "breakdown" -> {
                long to = parseLong(q.get("to"), now);
                long from = parseLong(q.get("from"), to - 60_000);
                yield store.breakdownJson(Math.min(from, to), to).toString();
            }
            case "spikes" -> store.spikesJson((int) clamp(parseLong(q.get("limit"), 100), 1, 300)).toString();
            default -> null;
        };
        if (body == null) {
            sendJson(ex, 404, "{\"error\":\"not found\"}");
        } else {
            sendJson(ex, 200, body);
        }
    }

    private boolean authorized(HttpExchange ex, Map<String, String> q) {
        String token = config.accessToken;
        if (token == null || token.isEmpty()) return true;
        String given = ex.getRequestHeaders().getFirst("X-Token");
        if (given == null) {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (auth != null && auth.startsWith("Bearer ")) given = auth.substring(7);
        }
        if (given == null) given = q.get("token");
        return given != null && MessageDigest.isEqual(bytes(given), bytes(token));
    }

    // ------------------------------------------------------------------ static files

    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "text/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "svg", "image/svg+xml",
            "png", "image/png",
            "ico", "image/x-icon",
            "json", "application/json; charset=utf-8",
            "woff2", "font/woff2");

    private void handleStatic(HttpExchange ex, String path) throws IOException {
        if (path.isEmpty() || path.equals("/")) path = "/index.html";
        // Only plain relative names below /web; no traversal, no odd characters.
        if (path.contains("..") || path.contains("\\") || path.contains("//") || !path.matches("[A-Za-z0-9/._-]+")) {
            send(ex, 404, "text/plain; charset=utf-8", bytes("Not found"), false);
            return;
        }
        byte[] data = readResource("web" + path);
        if (data == null && !path.contains(".")) {
            data = readResource("web/index.html"); // client-side routes
            path = "/index.html";
        }
        if (data == null) {
            if (path.equals("/index.html")) {
                send(ex, 200, "text/html; charset=utf-8", bytes("<h1>Fabric Profiler</h1><p>The dashboard was not built into this jar. "
                        + "Build with <code>gradlew build</code> (needs Node.js). The API is available under <a href=\"/api/live\">/api/live</a>.</p>"), false);
            } else {
                send(ex, 404, "text/plain; charset=utf-8", bytes("Not found"), false);
            }
            return;
        }
        String ext = path.substring(path.lastIndexOf('.') + 1);
        if (path.startsWith("/assets/")) {
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=31536000, immutable");
        } else {
            ex.getResponseHeaders().set("Cache-Control", "no-cache");
        }
        boolean compressible = !ext.equals("png") && !ext.equals("woff2") && !ext.equals("ico");
        send(ex, 200, TYPES.getOrDefault(ext, "application/octet-stream"), data, compressible);
    }

    private byte[] readResource(String name) {
        byte[] cached = staticCache.get(name);
        if (cached != null) return cached;
        try (InputStream in = WebServer.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) return null;
            byte[] data = in.readAllBytes();
            staticCache.put(name, data);
            return data;
        } catch (IOException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ helpers

    private void sendJson(HttpExchange ex, int status, String json) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        send(ex, status, "application/json; charset=utf-8", bytes(json), true);
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body, boolean compressible) throws IOException {
        var h = ex.getResponseHeaders();
        h.set("Content-Type", type);
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "no-referrer");
        h.set("X-Frame-Options", "DENY");
        h.set("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
                + "connect-src 'self'; frame-ancestors 'none'");
        String accept = ex.getRequestHeaders().getFirst("Accept-Encoding");
        if (compressible && body.length > 1024 && accept != null && accept.contains("gzip")) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(body.length / 4);
            try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
                gz.write(body);
            }
            body = bos.toByteArray();
            h.set("Content-Encoding", "gzip");
            h.set("Vary", "Accept-Encoding");
        }
        boolean head = ex.getRequestMethod().equals("HEAD");
        ex.sendResponseHeaders(status, head ? -1 : body.length);
        if (!head) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        }
    }

    private String clientIp(HttpExchange ex) {
        if (config.trustProxyHeaders) {
            String fwd = ex.getRequestHeaders().getFirst("X-Forwarded-For");
            if (fwd != null && !fwd.isBlank()) return fwd.split(",")[0].trim();
        }
        return ex.getRemoteAddress().getAddress().getHostAddress();
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String part : raw.split("&")) {
            int i = part.indexOf('=');
            if (i <= 0) continue;
            m.put(URLDecoder.decode(part.substring(0, i), StandardCharsets.UTF_8),
                    URLDecoder.decode(part.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    private static long parseLong(String s, long def) {
        if (s == null) return def;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static long clamp(long v, long min, long max) {
        return Math.max(min, Math.min(max, v));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Token bucket per client IP. */
    private static final class RateLimiter {
        private final double perSecond;
        private final double burst;
        private final Map<String, double[]> buckets = new ConcurrentHashMap<>(); // {tokens, lastNanos}
        private long lastCleanup = System.nanoTime();

        RateLimiter(int perSecond) {
            this.perSecond = perSecond;
            this.burst = perSecond * 2.0;
        }

        boolean allow(String ip) {
            long now = System.nanoTime();
            if (now - lastCleanup > 60_000_000_000L) {
                lastCleanup = now;
                buckets.values().removeIf(b -> now - (long) b[1] > 60_000_000_000L);
            }
            double[] b = buckets.computeIfAbsent(ip, k -> new double[]{burst, now});
            synchronized (b) {
                double elapsed = (now - (long) b[1]) / 1e9;
                b[0] = Math.min(burst, b[0] + elapsed * perSecond);
                b[1] = now;
                if (b[0] < 1) return false;
                b[0] -= 1;
                return true;
            }
        }
    }
}
