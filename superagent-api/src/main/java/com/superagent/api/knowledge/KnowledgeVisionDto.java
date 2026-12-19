package com.superagent.api.knowledge;

/**
 * The company's vision model for images and scanned PDFs in the built-in knowledge base; the key is never returned.
 *
 * @param configured whether scans and images are read: a url and a model are saved
 */
public record KnowledgeVisionDto(boolean configured, String url, String model) {

    /**
     * A save: null keeps the saved value, a blank url or model turns vision off.
     *
     * @param key the API key, encrypted before it is stored; blank keeps the saved one
     */
    public record Set(String url, String model, String key) {
    }
}
