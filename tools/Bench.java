import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Performance harness for the report. Single file, no dependencies:
 *
 *     java tools/Bench.java                       (defaults: --base http://localhost:8080 --messages 200 --concurrency 8)
 *     java tools/Bench.java --messages 500 --concurrency 16
 *
 * Start Identity, Chat Core, Real-time Gateway, API Gateway and RabbitMQ first. It creates two throw-away
 * users and one conversation, then measures:
 *   1. http-sequential   : REST send, one at a time                  (latency)
 *   2. stomp-ack         : STOMP send -> private ack, one at a time  (latency)
 *   3. stomp-end-to-end  : STOMP send -> live push on the receiver    (latency, one clock)
 *   4. http-concurrent   : REST send from N threads                   (throughput)
 *   5. stomp-burst       : STOMP send, all pipelined                  (throughput)
 * Finally it reads the history back and proves no message was lost, duplicated or out of sequence.
 * Raw samples go to docs/performance-results/bench-<time>.csv, the summary to the matching -summary.txt.
 */
public class Bench {

    static String base = "http://localhost:8080";
    static int n = 200;
    static int concurrency = 8;

    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    static final List<String> csv = new ArrayList<>();
    static final StringBuilder summary = new StringBuilder();

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < args.length - 1; i++) {
            switch (args[i]) {
                case "--base" -> base = args[i + 1].replaceAll("/+$", "");
                case "--messages" -> n = Integer.parseInt(args[i + 1]);
                case "--concurrency" -> concurrency = Integer.parseInt(args[i + 1]);
                default -> { }
            }
        }
        say("Benchmark against " + base + "  (messages per phase: " + n + ", concurrency: " + concurrency + ")");
        csv.add("phase,index,latency_ms");

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        User a = register("bench_a_" + suffix);
        User b = register("bench_b_" + suffix);
        String conversationId = field(post("/api/conversations/private", a.token,
                "{\"targetUserId\":\"" + b.id + "\"}"), "id");
        say("Users and conversation ready.");

        // 1. HTTP, sequential
        List<Double> httpSeq = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            long t0 = System.nanoTime();
            post("/api/messages", a.token, sendBody(UUID.randomUUID().toString(), conversationId, "http " + i));
            httpSeq.add(ms(System.nanoTime() - t0));
        }
        record("http-sequential", httpSeq);

        // 2 + 3. STOMP, sequential (ack latency and end-to-end latency)
        StompSocket sa = new StompSocket(a.token);
        StompSocket sb = new StompSocket(b.token);
        sa.subscribe("/user/queue/acks");
        sb.subscribe("/topic/conversations." + conversationId);
        Thread.sleep(1500); // let the server finish the membership check and register both subscriptions

        List<Double> stompAck = new ArrayList<>();
        List<Double> stompE2e = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String cid = UUID.randomUUID().toString();
            Pending p = new Pending();
            sa.pending.put(cid, p);
            sb.pending.put(cid, p);
            p.t0 = System.nanoTime();
            sa.send("/app/chat.send", sendBody(cid, conversationId, "stomp " + i));
            long ack = p.ack.get(10, TimeUnit.SECONDS);
            long live = p.live.get(10, TimeUnit.SECONDS);
            stompAck.add(ms(ack - p.t0));
            stompE2e.add(ms(live - p.t0));
            sa.pending.remove(cid);
            sb.pending.remove(cid);
        }
        record("stomp-ack", stompAck);
        record("stomp-end-to-end", stompE2e);

        // 4. HTTP, concurrent (throughput)
        List<Double> httpConc = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        long start = System.nanoTime();
        List<Future<Double>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int idx = i;
            futures.add(pool.submit(() -> {
                long t0 = System.nanoTime();
                post("/api/messages", a.token, sendBody(UUID.randomUUID().toString(), conversationId, "conc " + idx));
                return ms(System.nanoTime() - t0);
            }));
        }
        for (Future<Double> f : futures) httpConc.add(f.get());
        double httpSeconds = (System.nanoTime() - start) / 1e9;
        pool.shutdown();
        record("http-concurrent", httpConc);
        throughput("http-concurrent", n, httpSeconds);

        // 5. STOMP burst (everything pipelined, then wait for every ack)
        List<Pending> burst = new ArrayList<>();
        List<String> burstIds = new ArrayList<>();
        start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            String cid = UUID.randomUUID().toString();
            Pending p = new Pending();
            p.t0 = System.nanoTime();
            sa.pending.put(cid, p);
            burst.add(p);
            burstIds.add(cid);
            sa.send("/app/chat.send", sendBody(cid, conversationId, "burst " + i));
        }
        List<Double> burstAck = new ArrayList<>();
        for (Pending p : burst) burstAck.add(ms(p.ack.get(30, TimeUnit.SECONDS) - p.t0));
        double burstSeconds = (System.nanoTime() - start) / 1e9;
        record("stomp-burst", burstAck);
        throughput("stomp-burst", n, burstSeconds);

        sa.close();
        sb.close();

        verify(a.token, conversationId, n * 4);

        Path dir = Path.of("docs", "performance-results");
        Files.createDirectories(dir);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Files.write(dir.resolve("bench-" + stamp + ".csv"), csv, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("bench-" + stamp + "-summary.txt"), summary.toString());
        say("\nSaved docs/performance-results/bench-" + stamp + ".csv and -summary.txt");
        System.exit(0); // the HTTP client keeps non-daemon threads alive
    }

    // ---------------------------------------------------------------- results

    static void record(String phase, List<Double> samples) {
        for (int i = 0; i < samples.size(); i++) csv.add(phase + "," + i + "," + String.format("%.3f", samples.get(i)));
        double[] s = samples.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        double mean = Arrays.stream(s).average().orElse(0);
        say(String.format("%-17s n=%-5d mean=%8.2f  p50=%8.2f  p95=%8.2f  p99=%8.2f  max=%8.2f  (ms)",
                phase, s.length, mean, pct(s, 0.50), pct(s, 0.95), pct(s, 0.99), s[s.length - 1]));
    }

    static void throughput(String phase, int count, double seconds) {
        say(String.format("%-17s %d messages in %.2f s  =>  %.1f msg/s", phase, count, seconds, count / seconds));
    }

    static double pct(double[] sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, idx))];
    }

    static double ms(long nanos) {
        return nanos / 1e6;
    }

    static void say(String line) {
        System.out.println(line);
        summary.append(line).append('\n');
    }

    /** Reads the whole conversation back and checks: all messages present, sequences 1..N, no repeated clientMessageId. */
    static void verify(String token, String conversationId, int expected) throws Exception {
        long after = 0;
        boolean more = true;
        List<Long> seqs = new ArrayList<>();
        Set<String> cids = new HashSet<>();
        int duplicates = 0;
        while (more) {
            String body = get("/api/conversations/" + conversationId + "/messages?after=" + after + "&limit=100", token);
            Matcher ms = Pattern.compile("\"serverSequence\"\\s*:\\s*(\\d+)").matcher(body);
            while (ms.find()) seqs.add(Long.parseLong(ms.group(1)));
            Matcher mc = Pattern.compile("\"clientMessageId\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
            while (mc.find()) if (!cids.add(mc.group(1))) duplicates++;
            after = Long.parseLong(field(body, "nextAfter", true));
            more = body.contains("\"hasMore\":true");
        }
        boolean gapless = true;
        for (int i = 0; i < seqs.size(); i++) if (seqs.get(i) != i + 1) gapless = false;
        boolean ok = seqs.size() == expected && gapless && duplicates == 0;
        say(String.format("%nVERIFY: expected %d messages, stored %d, sequences gapless=%b, duplicate clientMessageIds=%d  => %s",
                expected, seqs.size(), gapless, duplicates, ok ? "PASS (nothing lost, nothing duplicated)" : "FAIL"));
    }

    // ---------------------------------------------------------------- HTTP helpers

    record User(String id, String token) { }

    static User register(String username) throws Exception {
        post("/api/auth/register", null, "{\"username\":\"" + username + "\",\"email\":\"" + username
                + "@example.com\",\"password\":\"bench-password-1\",\"displayName\":\"" + username + "\"}");
        String login = post("/api/auth/login", null, "{\"username\":\"" + username + "\",\"password\":\"bench-password-1\"}");
        return new User(field(login, "userId"), field(login, "accessToken"));
    }

    static String sendBody(String clientMessageId, String conversationId, String text) {
        return "{\"clientMessageId\":\"" + clientMessageId + "\",\"conversationId\":\"" + conversationId
                + "\",\"content\":\"" + text + "\"}";
    }

    static String post(String path, String token, String json) throws IOException, InterruptedException {
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        if (token != null) rb.header("Authorization", "Bearer " + token);
        HttpResponse<String> res = HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) throw new IOException("POST " + path + " -> HTTP " + res.statusCode() + " " + res.body());
        return res.body();
    }

    static String get(String path, String token) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).GET().build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) throw new IOException("GET " + path + " -> HTTP " + res.statusCode() + " " + res.body());
        return res.body();
    }

    static String field(String json, String name) {
        return field(json, name, false);
    }

    static String field(String json, String name, boolean numeric) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*" + (numeric ? "(\\d+)" : "\"([^\"]*)\"")).matcher(json);
        if (!m.find()) throw new IllegalStateException("Field '" + name + "' not found in: " + json);
        return m.group(1);
    }

    // ---------------------------------------------------------------- STOMP over WebSocket

    static final class Pending {
        volatile long t0;
        final CompletableFuture<Long> ack = new CompletableFuture<>();
        final CompletableFuture<Long> live = new CompletableFuture<>();
    }

    /** A bare-bones STOMP client on java.net.http.WebSocket. */
    static final class StompSocket implements WebSocket.Listener {
        final Map<String, Pending> pending = new ConcurrentHashMap<>();
        final CompletableFuture<Void> connected = new CompletableFuture<>();
        final ScheduledExecutorService beat = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "bench-heartbeat");
            t.setDaemon(true);
            return t;
        });
        final StringBuilder partial = new StringBuilder();
        final WebSocket ws;
        int subs = 0;

        StompSocket(String token) throws Exception {
            String url = base.replaceFirst("^http", "ws") + "/ws";
            ws = HTTP.newWebSocketBuilder().subprotocols("v12.stomp").buildAsync(URI.create(url), this).get(10, TimeUnit.SECONDS);
            sendRaw("CONNECT\naccept-version:1.2\nheart-beat:10000,10000\nAuthorization:Bearer " + token + "\n\n\0");
            connected.get(10, TimeUnit.SECONDS);
            beat.scheduleAtFixedRate(() -> { try { sendRaw("\n"); } catch (Exception ignored) { } }, 5, 5, TimeUnit.SECONDS);
        }

        synchronized void sendRaw(String text) throws Exception {
            ws.sendText(text, true).get(10, TimeUnit.SECONDS); // one send at a time, as the API requires
        }

        void subscribe(String destination) throws Exception {
            sendRaw("SUBSCRIBE\nid:sub-" + (subs++) + "\ndestination:" + destination + "\nack:auto\n\n\0");
        }

        void send(String destination, String json) throws Exception {
            sendRaw("SEND\ndestination:" + destination + "\ncontent-type:application/json\n\n" + json + "\0");
        }

        void close() {
            beat.shutdownNow();
            try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(3, TimeUnit.SECONDS); } catch (Exception ignored) { }
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                String text = partial.toString();
                partial.setLength(0);
                handle(text, System.nanoTime());
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            connected.completeExceptionally(error);
            System.err.println("WebSocket error: " + error);
        }

        private void handle(String text, long now) {
            String t = text.replaceFirst("^\n+", "");
            if (t.isEmpty()) return; // heartbeat
            int nl = t.indexOf('\n');
            String command = nl < 0 ? t : t.substring(0, nl);
            switch (command) {
                case "CONNECTED" -> connected.complete(null);
                case "ERROR" -> {
                    connected.completeExceptionally(new IllegalStateException(t));
                    System.err.println("STOMP ERROR: " + t.replace('\0', ' '));
                }
                case "MESSAGE" -> {
                    String cid = clientId(t);
                    Pending p = cid == null ? null : pending.get(cid);
                    if (p != null) {
                        if (t.contains("\"status\"")) {          // private ack on /user/queue/acks
                            if (t.contains("\"status\":\"ACCEPTED\"")) p.ack.complete(now);
                            else p.ack.completeExceptionally(new IllegalStateException("not accepted: " + t.replace('\0', ' ')));
                        } else {                                   // live push on /topic/conversations.{id}
                            p.live.complete(now);
                        }
                    }
                }
                default -> { }
            }
        }

        private static String clientId(String frame) {
            Matcher m = Pattern.compile("\"clientMessageId\"\\s*:\\s*\"([^\"]+)\"").matcher(frame);
            return m.find() ? m.group(1) : null;
        }
    }
}
