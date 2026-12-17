package com.searchforge.answer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Free, local generative answers through Ollama (https://ollama.com), which runs open models such as
 * Llama 3.2 on your own machine. No account or API key; if Ollama is not running, answers fall back to
 * extractive quotes.
 *
 * The model is told to answer only from the numbered sources and cite them as [n]. Markers that point at
 * sources that do not exist are removed, and each citation is backed by the source sentence that best matches
 * the claim, so every citation in the response can be checked against the page.
 */
public class OllamaAnswerGenerator implements AnswerGenerator {

    public static final String NAME = "ollama";

    private static final Logger log = LoggerFactory.getLogger(OllamaAnswerGenerator.class);
    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,2})]");
    private static final long AVAILABILITY_TTL_MS = 30_000;

    static final String SYSTEM_PROMPT = """
            You answer questions using only the numbered sources provided.
            Write 2 to 4 plain sentences. After each claim, cite the source it came from as [1], [2] and so on.
            If the sources do not contain the answer, say that the indexed pages do not cover it.
            Do not use outside knowledge and do not invent sources.""";

    private final AnswerProperties properties;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();
    private volatile long availabilityCheckedAt;
    private volatile boolean available;

    public OllamaAnswerGenerator(AnswerProperties properties) {
        this(properties, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    OllamaAnswerGenerator(AnswerProperties properties, HttpClient http) {
        this.properties = properties;
        this.http = http;
    }

    @Override
    public String name() {
        return NAME;
    }

    /** True when Ollama answers on its URL and has the configured model pulled. Cached for 30 seconds. */
    @Override
    public boolean isAvailable() {
        long now = System.currentTimeMillis();
        if (now - availabilityCheckedAt < AVAILABILITY_TTL_MS) {
            return available;
        }
        boolean result = false;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/api/tags"))
                    .timeout(Duration.ofMillis(800)).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                result = hasModel(json.readTree(response.body()), properties.getOllamaModel());
                if (!result) {
                    log.info("Ollama is running but model '{}' is not pulled; run: ollama pull {}",
                            properties.getOllamaModel(), properties.getOllamaModel());
                }
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            result = false;
        }
        available = result;
        availabilityCheckedAt = now;
        return result;
    }

    static boolean hasModel(JsonNode tags, String model) {
        if (tags == null || model == null) {
            return false;
        }
        String wanted = model.toLowerCase(Locale.ROOT);
        for (JsonNode m : tags.path("models")) {
            String name = m.path("name").asText("").toLowerCase(Locale.ROOT);
            if (name.equals(wanted) || name.equals(wanted + ":latest") || (!wanted.contains(":") && name.startsWith(wanted + ":"))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public GeneratedAnswer generate(String query, List<AnswerSource> sources) {
        try {
            ObjectNode body = json.createObjectNode();
            body.put("model", properties.getOllamaModel());
            body.put("stream", false);
            body.putObject("options").put("temperature", 0.2);
            ArrayNode messages = body.putArray("messages");
            messages.addObject().put("role", "system").put("content", SYSTEM_PROMPT);
            messages.addObject().put("role", "user").put("content", buildPrompt(query, sources));

            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/api/chat"))
                    .timeout(Duration.ofSeconds(Math.max(5, properties.getOllamaTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Ollama returned HTTP " + response.statusCode());
            }
            String text = json.readTree(response.body()).path("message").path("content").asText("");
            return assemble(text, sources, properties.getOllamaModel());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ollama request interrupted", e);
        } catch (java.io.IOException e) {
            availabilityCheckedAt = 0; // re-check next time
            throw new IllegalStateException("Ollama request failed: " + e.getMessage(), e);
        }
    }

    String buildPrompt(String query, List<AnswerSource> sources) {
        int budget = Math.max(200, properties.getMaxSourceChars());
        StringBuilder prompt = new StringBuilder("Sources:\n\n");
        for (AnswerSource source : sources) {
            String text = source.text() == null ? "" : source.text();
            if (text.length() > budget) {
                text = text.substring(0, budget);
            }
            prompt.append('[').append(source.index()).append("] ")
                    .append(source.title() == null ? "" : source.title()).append('\n')
                    .append(text).append("\n\n");
        }
        prompt.append("Question: ").append(query).append('\n');
        return prompt.toString();
    }

    /** Drops invalid [n] markers and backs each valid one with the best-matching sentence of that source. */
    static GeneratedAnswer assemble(String raw, List<AnswerSource> sources, String model) {
        String text = raw == null ? "" : raw.replaceAll("(?s)<think>.*?</think>", "").trim();
        Set<Integer> valid = new LinkedHashSet<>();
        sources.forEach(s -> valid.add(s.index()));

        StringBuilder cleaned = new StringBuilder();
        Matcher m = MARKER.matcher(text);
        int last = 0;
        while (m.find()) {
            cleaned.append(text, last, m.start());
            if (valid.contains(Integer.parseInt(m.group(1)))) {
                cleaned.append(m.group());
            }
            last = m.end();
        }
        cleaned.append(text.substring(last));
        String answer = cleaned.toString().replaceAll("[ \\t]{2,}", " ").replaceAll(" +([.,;:])", "$1").trim();

        List<AnswerCitation> citations = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String sentence : answer.split("(?<=[.!?])\\s+")) {
            Matcher sm = MARKER.matcher(sentence);
            while (sm.find()) {
                int index = Integer.parseInt(sm.group(1));
                AnswerSource source = sources.stream().filter(s -> s.index() == index).findFirst().orElse(null);
                if (source == null) {
                    continue;
                }
                String quote = bestSentence(source.text(), MARKER.matcher(sentence).replaceAll(""));
                if (seen.add(index + "|" + quote)) {
                    citations.add(new AnswerCitation(index, source.docId(), source.title(), source.url(), quote));
                }
            }
        }
        return new GeneratedAnswer(answer, citations, NAME, model, false, null);
    }

    private static String bestSentence(String sourceText, String claim) {
        if (sourceText == null || sourceText.isBlank()) {
            return "";
        }
        Set<String> claimTerms = terms(claim);
        String best = "";
        double bestScore = -1;
        for (String sentence : sourceText.split("(?<=[.!?])\\s+")) {
            Set<String> words = terms(sentence);
            if (words.isEmpty()) {
                continue;
            }
            long overlap = words.stream().filter(claimTerms::contains).count();
            double score = overlap / Math.sqrt(words.size());
            if (score > bestScore) {
                bestScore = score;
                best = sentence.trim();
            }
        }
        return best.length() > 300 ? best.substring(0, 300) + "…" : best;
    }

    private static Set<String> terms(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String t : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (t.length() > 2) {
                out.add(t);
            }
        }
        return out;
    }

    private String baseUrl() {
        String url = properties.getOllamaUrl() == null ? "" : properties.getOllamaUrl().trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
