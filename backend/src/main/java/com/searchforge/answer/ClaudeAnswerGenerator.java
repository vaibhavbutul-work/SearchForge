package com.searchforge.answer;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCitationCharLocation;
import com.anthropic.models.beta.messages.BetaCitationsConfigParam;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaPlainTextSource;
import com.anthropic.models.beta.messages.BetaRequestDocumentBlock;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlock;
import com.anthropic.models.beta.messages.BetaTextCitation;
import com.anthropic.models.beta.messages.MessageCreateParams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Generative answer provider backed by Claude with native document citations.
 *
 * Each retrieved source is sent as a plain-text document block with citations enabled, so every claim in the
 * response is tied to a verbatim character span of a specific source. Those spans become [n] markers and
 * {@link AnswerCitation} quotes, which keeps the answer grounded and auditable.
 */
public class ClaudeAnswerGenerator implements AnswerGenerator {

    public static final String NAME = "claude";

    private static final Logger log = LoggerFactory.getLogger(ClaudeAnswerGenerator.class);

    private static final String SYSTEM_PROMPT = """
            You answer search queries for SearchForge, a search engine, using only the documents provided.
            Write a direct, concise answer of at most about 120 words in plain prose (no headings or lists).
            Ground every factual statement in the documents. If the documents do not contain the answer,
            say so in one sentence instead of guessing.""";

    /** Plain-text record of one response text block and the sources it cites, independent of SDK types. */
    record CitedSpan(String text, List<SpanCitation> citations) {}

    record SpanCitation(int documentIndex, String citedText) {}

    private final AnswerProperties properties;
    private final Supplier<AnthropicClient> clientSupplier;
    private volatile AnthropicClient client;

    public ClaudeAnswerGenerator(AnswerProperties properties) {
        this(properties, AnthropicOkHttpClient::fromEnv);
    }

    ClaudeAnswerGenerator(AnswerProperties properties, Supplier<AnthropicClient> clientSupplier) {
        this.properties = properties;
        this.clientSupplier = clientSupplier;
    }

    @Override
    public String name() {
        return NAME;
    }

    /**
     * Credentials are detected from the environment. With provider=claude the generator is attempted even
     * without these variables, since the SDK also resolves `ant auth login` profiles.
     */
    /** Paid API: only used when explicitly selected with provider=claude. */
    @Override
    public boolean isFree() {
        return false;
    }

    @Override
    public boolean isAvailable() {
        return hasEnv("ANTHROPIC_API_KEY") || hasEnv("ANTHROPIC_AUTH_TOKEN");
    }

    @Override
    public GeneratedAnswer generate(String query, List<AnswerSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return GeneratedAnswer.empty(NAME);
        }

        List<BetaContentBlockParam> content = new ArrayList<>();
        for (AnswerSource source : sources) {
            BetaRequestDocumentBlock document = BetaRequestDocumentBlock.builder()
                    .source(BetaPlainTextSource.builder().data(truncate(source.text())).build())
                    .title(source.title() != null && !source.title().isBlank() ? source.title() : source.url())
                    .context("Source [" + source.index() + "] " + source.url())
                    .citations(BetaCitationsConfigParam.builder().enabled(true).build())
                    .build();
            content.add(BetaContentBlockParam.ofDocument(document));
        }
        content.add(BetaContentBlockParam.ofText("Search query: " + query));

        MessageCreateParams params = MessageCreateParams.builder()
                .model(properties.getModel())
                .maxTokens(4096L)
                .system(SYSTEM_PROMPT)
                .outputConfig(BetaOutputConfig.builder().effort(effort()).build())
                .addUserMessageOfContentBlockParams(content)
                // Server-side refusal fallback: a declined request is retried on a fallback model automatically
                .fallbacksDefault()
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .build();

        BetaMessage response = client().beta().messages().create(params);

        if (response.stopReason().filter(BetaStopReason.REFUSAL::equals).isPresent()) {
            throw new IllegalStateException("Claude declined to answer this query");
        }

        List<CitedSpan> spans = new ArrayList<>();
        for (BetaContentBlock block : response.content()) {
            block.text().ifPresent(text -> spans.add(toSpan(text)));
        }
        return assemble(spans, sources, properties.getModel());
    }

    private static CitedSpan toSpan(BetaTextBlock text) {
        List<SpanCitation> citations = new ArrayList<>();
        for (BetaTextCitation citation : text.citations().orElse(List.of())) {
            citation.charLocation().ifPresent((BetaCitationCharLocation location) ->
                    citations.add(new SpanCitation((int) location.documentIndex(), location.citedText())));
        }
        return new CitedSpan(text.text(), citations);
    }

    /**
     * Converts response spans into answer text with [n] markers. Package-private for unit testing without the API.
     */
    static GeneratedAnswer assemble(List<CitedSpan> spans, List<AnswerSource> sources, String model) {
        StringBuilder answer = new StringBuilder();
        List<AnswerCitation> citations = new ArrayList<>();
        Set<String> seenQuotes = new LinkedHashSet<>();

        for (CitedSpan span : spans) {
            answer.append(span.text());
            Set<Integer> markers = new LinkedHashSet<>();
            for (SpanCitation citation : span.citations()) {
                if (citation.documentIndex() < 0 || citation.documentIndex() >= sources.size()) {
                    continue;
                }
                AnswerSource source = sources.get(citation.documentIndex());
                markers.add(source.index());
                String quote = citation.citedText() != null ? citation.citedText().trim() : "";
                if (seenQuotes.add(source.index() + "|" + quote)) {
                    citations.add(new AnswerCitation(source.index(), source.docId(), source.title(), source.url(), quote));
                }
            }
            if (!markers.isEmpty()) {
                // Place markers before trailing whitespace so they hug the claim they support
                int end = answer.length();
                while (end > 0 && Character.isWhitespace(answer.charAt(end - 1))) {
                    end--;
                }
                StringBuilder marks = new StringBuilder();
                for (int marker : markers) {
                    marks.append(" [").append(marker).append(']');
                }
                answer.insert(end, marks);
            }
        }
        return new GeneratedAnswer(answer.toString().trim(), citations, NAME, model, false, null);
    }

    private BetaOutputConfig.Effort effort() {
        Map<String, BetaOutputConfig.Effort> levels = Map.of(
                "low", BetaOutputConfig.Effort.LOW,
                "medium", BetaOutputConfig.Effort.MEDIUM,
                "high", BetaOutputConfig.Effort.HIGH,
                "xhigh", BetaOutputConfig.Effort.XHIGH,
                "max", BetaOutputConfig.Effort.MAX);
        String configured = properties.getEffort() != null ? properties.getEffort().toLowerCase(Locale.ROOT) : "medium";
        return levels.getOrDefault(configured, BetaOutputConfig.Effort.MEDIUM);
    }

    private String truncate(String text) {
        String value = text != null ? text : "";
        int limit = Math.max(500, properties.getMaxSourceChars());
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    private AnthropicClient client() {
        AnthropicClient current = client;
        if (current == null) {
            synchronized (this) {
                current = client;
                if (current == null) {
                    log.info("Initializing Anthropic client for cited answer generation (model: {})", properties.getModel());
                    current = clientSupplier.get();
                    client = current;
                }
            }
        }
        return current;
    }

    private static boolean hasEnv(String name) {
        String value = System.getenv(name);
        return value != null && !value.isBlank();
    }
}
