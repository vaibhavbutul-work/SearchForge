package com.searchforge.rerank;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.searchforge.semantic.tokenizer.TokenizationResult;
import com.searchforge.semantic.tokenizer.Tokenizer;
import com.searchforge.semantic.tokenizer.WordPieceTokenizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Cross-encoder reranker running {@code cross-encoder/ms-marco-MiniLM-L-6-v2} locally with ONNX Runtime.
 *
 * Unlike the bi-encoder used for retrieval, which embeds query and document separately, a cross-encoder reads
 * the pair together as {@code [CLS] query [SEP] passage [SEP]} with segment ids 0/1, so every query token attends
 * to every passage token. That is far more accurate, but it costs one model pass per candidate, so it is only
 * applied to the top few first-stage results. The output logit is the relevance score.
 */
public class OnnxCrossEncoderReranker implements Reranker, AutoCloseable {

    public static final String NAME = "ms-marco-MiniLM-L-6-v2";

    private static final Logger log = LoggerFactory.getLogger(OnnxCrossEncoderReranker.class);
    private static final int MAX_QUERY_TOKENS = 64;

    private final RerankProperties properties;
    private final WordPieceTokenizer tokenizer;
    private final Object initLock = new Object();
    private volatile OrtSession session;
    private OrtEnvironment environment;

    public OnnxCrossEncoderReranker(RerankProperties properties, Tokenizer tokenizer) {
        this.properties = properties;
        if (!(tokenizer instanceof WordPieceTokenizer wordPiece)) {
            throw new IllegalArgumentException("Cross-encoder requires the BERT WordPiece tokenizer");
        }
        this.tokenizer = wordPiece;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean isAvailable() {
        String path = properties.resolveModelPath();
        return !path.isBlank() && new File(path).isFile();
    }

    @Override
    public float[] score(String query, List<String> passages) {
        if (passages == null || passages.isEmpty()) {
            return new float[0];
        }
        OrtSession activeSession = session();

        int batch = passages.size();
        int maxLen = Math.max(16, properties.getMaxSequenceLength());
        long[] queryTokens = innerTokens(tokenizer.tokenize(query, MAX_QUERY_TOKENS + 2));

        long[][] pairs = new long[batch][];
        long[][] segments = new long[batch][];
        int batchLen = 0;
        for (int b = 0; b < batch; b++) {
            int passageBudget = Math.max(1, maxLen - queryTokens.length - 3);
            long[] passageTokens = innerTokens(tokenizer.tokenize(passages.get(b), passageBudget + 2));
            int length = queryTokens.length + passageTokens.length + 3;
            long[] ids = new long[length];
            long[] types = new long[length];
            int i = 0;
            ids[i++] = tokenizer.getClsTokenId();
            for (long token : queryTokens) ids[i++] = token;
            ids[i++] = tokenizer.getSepTokenId();
            int passageStart = i;
            for (long token : passageTokens) ids[i++] = token;
            ids[i] = tokenizer.getSepTokenId();
            for (int t = passageStart; t < length; t++) types[t] = 1L;
            pairs[b] = ids;
            segments[b] = types;
            batchLen = Math.max(batchLen, length);
        }

        long[][] inputIds = new long[batch][batchLen];
        long[][] attention = new long[batch][batchLen];
        long[][] tokenTypes = new long[batch][batchLen];
        for (int b = 0; b < batch; b++) {
            for (int t = 0; t < batchLen; t++) {
                boolean real = t < pairs[b].length;
                inputIds[b][t] = real ? pairs[b][t] : tokenizer.getPadTokenId();
                attention[b][t] = real ? 1L : 0L;
                tokenTypes[b][t] = real ? segments[b][t] : 0L;
            }
        }

        Map<String, OnnxTensor> inputs = new HashMap<>();
        try {
            inputs.put("input_ids", OnnxTensor.createTensor(environment, inputIds));
            inputs.put("attention_mask", OnnxTensor.createTensor(environment, attention));
            if (activeSession.getInputNames().contains("token_type_ids")) {
                inputs.put("token_type_ids", OnnxTensor.createTensor(environment, tokenTypes));
            }
            try (OrtSession.Result result = activeSession.run(inputs)) {
                OnnxValue output = result.get(0);
                float[][] logits = (float[][]) output.getValue(); // shape [batch, 1]
                float[] scores = new float[batch];
                for (int b = 0; b < batch; b++) {
                    scores[b] = logits[b][0];
                }
                return scores;
            }
        } catch (OrtException e) {
            throw new IllegalStateException("Cross-encoder inference failed: " + e.getMessage(), e);
        } finally {
            inputs.values().forEach(OnnxTensor::close);
        }
    }

    /** Strips [CLS] and [SEP] from a single-sequence tokenization. */
    private static long[] innerTokens(TokenizationResult result) {
        long[] ids = result.tokenIds();
        if (ids.length <= 2) {
            return new long[0];
        }
        long[] inner = new long[ids.length - 2];
        System.arraycopy(ids, 1, inner, 0, inner.length);
        return inner;
    }

    private OrtSession session() {
        OrtSession current = session;
        if (current != null) {
            return current;
        }
        synchronized (initLock) {
            if (session == null) {
                String path = properties.resolveModelPath();
                if (path.isBlank() || !new File(path).isFile()) {
                    throw new IllegalStateException("Cross-encoder model not found; run scripts/download-model");
                }
                try {
                    environment = OrtEnvironment.getEnvironment("SearchForgeEmbeddingEnv");
                    OrtSession.SessionOptions options = new OrtSession.SessionOptions();
                    options.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
                    session = environment.createSession(path, options);
                    log.info("Loaded cross-encoder reranker {} from {}", NAME, path);
                } catch (OrtException e) {
                    throw new IllegalStateException("Failed to load cross-encoder model: " + e.getMessage(), e);
                }
            }
            return session;
        }
    }

    @Override
    public void close() throws OrtException {
        if (session != null) {
            session.close();
        }
    }
}
