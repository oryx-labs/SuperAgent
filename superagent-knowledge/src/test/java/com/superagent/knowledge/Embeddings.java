package com.superagent.knowledge;

import com.superagent.core.security.SecretCipher;
import com.superagent.core.settings.SystemSettingStore;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Embedding services for tests: one that is off, and one that answers with a fixed vector. */
final class Embeddings {

    private Embeddings() {
    }

    /** No model configured: the built-in base is searched by text only. */
    static KnowledgeEmbeddingService none() {
        return new KnowledgeEmbeddingService(settings(), cipher());
    }

    /** A model whose query embedding is always {@code vector}, so vector ranking is deterministic. */
    static KnowledgeEmbeddingService answering(float[] vector, String model, int dim) {
        return answering(vector, model, dim, 0);
    }

    /** As above, reporting {@code tokens} of input so the search's own usage can be checked. */
    static KnowledgeEmbeddingService answering(float[] vector, String model, int dim, long tokens) {
        return new KnowledgeEmbeddingService(settings(), cipher()) {
            @Override
            public Optional<Config> config() {
                return Optional.of(new Config("http://127.0.0.1:9/embeddings", model, dim));
            }

            @Override
            public EmbeddingResult embedAll(java.util.List<String> texts) {
                return new EmbeddingResult(java.util.List.of(vector), tokens);
            }
        };
    }

    /** A configured model whose endpoint fails, for the fallback to text. */
    static KnowledgeEmbeddingService failing(String model, int dim) {
        return new KnowledgeEmbeddingService(settings(), cipher()) {
            @Override
            public Optional<Config> config() {
                return Optional.of(new Config("http://127.0.0.1:9/embeddings", model, dim));
            }

            @Override
            public EmbeddingResult embedAll(java.util.List<String> texts) {
                throw new IllegalStateException("endpoint down");
            }
        };
    }

    static SystemSettingStore settings() {
        return new SystemSettingStore() {
            private final Map<String, String> values = new HashMap<>();

            @Override
            public Map<String, String> all() {
                return Map.copyOf(values);
            }

            @Override
            public void put(String key, String value) {
                if (value == null) {
                    values.remove(key);
                } else {
                    values.put(key, value);
                }
            }
        };
    }

    static SecretCipher cipher() {
        return new SecretCipher(Base64.getEncoder().encodeToString(new byte[32]), "");
    }
}
