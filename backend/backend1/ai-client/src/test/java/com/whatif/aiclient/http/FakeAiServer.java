package com.whatif.aiclient.http;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

/** 테스트용 가짜 FastAPI(JDK HttpServer). 받은 요청을 기록하고 handler가 정한 응답을 준다. */
final class FakeAiServer implements AutoCloseable {
    record Recorded(String method, String rawPath, Headers headers, String body) { }

    /** stallAfterHeaders: 헤더와 본문 일부만 보내고 delayMs 동안 멈춘다. */
    record Reply(int status, String body, long delayMs, boolean stallAfterHeaders) {
        static Reply json(int status, String body) { return new Reply(status, body, 0, false); }
        static Reply delayed(int status, String body, long delayMs) { return new Reply(status, body, delayMs, false); }
    }

    private final HttpServer server;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    final List<Recorded> requests = new CopyOnWriteArrayList<>();
    volatile Function<Recorded, Reply> handler = r -> Reply.json(500, "");

    FakeAiServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(pool);
        server.createContext("/", this::handle);
        server.start();
    }

    URI baseUrl() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }

    int calls() { return requests.size(); }

    Recorded last() { return requests.get(requests.size() - 1); }

    private void handle(HttpExchange ex) throws IOException {
        Recorded r = new Recorded(ex.getRequestMethod(), ex.getRequestURI().getRawPath(), ex.getRequestHeaders(),
                new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        requests.add(r);
        Reply reply = handler.apply(r);
        try {
            byte[] bytes = reply.body() == null ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            if (reply.stallAfterHeaders()) {
                ex.sendResponseHeaders(reply.status(), 0);   // chunked
                OutputStream os = ex.getResponseBody();
                os.write(bytes, 0, Math.min(1, bytes.length));
                os.flush();
                Thread.sleep(reply.delayMs());
                os.write(bytes, Math.min(1, bytes.length), Math.max(0, bytes.length - 1));
                os.close();
                return;
            }
            if (reply.delayMs() > 0) Thread.sleep(reply.delayMs());
            ex.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // 클라이언트가 timeout으로 끊은 경우
        } finally {
            ex.close();
        }
    }

    @Override
    public void close() {
        server.stop(0);
        pool.shutdownNow();
    }
}
