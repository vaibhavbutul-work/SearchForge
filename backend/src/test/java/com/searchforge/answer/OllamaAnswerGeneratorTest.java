package com.searchforge.answer;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Ollama (free local LLM) answer generator")
class OllamaAnswerGeneratorTest {

    private HttpServer server;

    private static final List<AnswerSource> SOURCES = List.of(
            new AnswerSource(1, 11, "BM25", "https://e.x/bm25",
                    "BM25 is a ranking function. It scores documents by term frequency and inverse document frequency."),
            new AnswerSource(2, 12, "Crawlers", "https://e.x/crawl",
                    "Crawlers fetch pages. Polite crawlers respect robots.txt."));

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private AnswerProperties fakeOllama(String tagsJson, String chatJson, AtomicReference<String> requestBody) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", ex -> respond(ex, tagsJson));
        server.createContext("/api/chat", ex -> {
            requestBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(ex, chatJson);
        });
        server.start();
        AnswerProperties properties = new AnswerProperties();
        properties.setOllamaUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        return properties;
    }

    private static void respond(com.sun.net.httpserver.HttpExchange ex, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    @DisplayName("Calls /api/chat with grounded sources and returns a cited answer")
    void generatesCitedAnswer() throws Exception {
        AtomicReference<String> sent = new AtomicReference<>();
        AnswerProperties properties = fakeOllama(
                "{\"models\":[{\"name\":\"llama3.2:3b\"}]}",
                "{\"message\":{\"role\":\"assistant\",\"content\":\"BM25 scores documents by term frequency [1]. Crawlers respect robots.txt [2] [7].\"}}",
                sent);
        OllamaAnswerGenerator generator = new OllamaAnswerGenerator(properties);

        assertTrue(generator.isAvailable());
        assertTrue(generator.isFree());
        GeneratedAnswer answer = generator.generate("how does bm25 work", SOURCES);

        assertTrue(sent.get().contains("\"stream\":false"));
        assertTrue(sent.get().contains("[1] BM25"), "prompt numbers the sources");
        assertEquals("ollama", answer.provider());
        assertFalse(answer.answer().contains("[7]"), "markers for missing sources are removed");
        assertEquals(2, answer.citations().size());
        assertTrue(answer.citations().get(0).quote().contains("term frequency"));
        assertEquals("https://e.x/crawl", answer.citations().get(1).url());
    }

    @Test
    @DisplayName("Unavailable when Ollama is down or the model is not pulled")
    void availability() throws Exception {
        AnswerProperties down = new AnswerProperties();
        down.setOllamaUrl("http://127.0.0.1:1");
        assertFalse(new OllamaAnswerGenerator(down).isAvailable());

        AnswerProperties noModel = fakeOllama("{\"models\":[{\"name\":\"mistral:7b\"}]}", "{}", new AtomicReference<>());
        assertFalse(new OllamaAnswerGenerator(noModel).isAvailable());
    }

    @Test
    @DisplayName("Model names match with or without a tag")
    void modelMatching() throws Exception {
        var tags = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree("{\"models\":[{\"name\":\"llama3.2:latest\"},{\"name\":\"qwen2.5:1.5b\"}]}");
        assertTrue(OllamaAnswerGenerator.hasModel(tags, "llama3.2"));
        assertTrue(OllamaAnswerGenerator.hasModel(tags, "qwen2.5:1.5b"));
        assertFalse(OllamaAnswerGenerator.hasModel(tags, "qwen2.5:7b"));
    }
}
