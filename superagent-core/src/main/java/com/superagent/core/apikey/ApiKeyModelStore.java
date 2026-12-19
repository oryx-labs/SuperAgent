package com.superagent.core.apikey;

import java.util.List;

/**
 * The models each of the company's API keys lists, kept in the database: the available-models record. Written in the
 * background when a key is added, changed, enabled or removed; read by the Models page for availability.
 */
public interface ApiKeyModelStore {

    /** Replaces the models recorded for one key. */
    void replaceKey(String keyId, List<ApiKeyModel> models);

    /** Drops a key's models (the key was deleted or disabled). */
    void deleteKey(String keyId);

    /** Every recorded row of the company. */
    List<ApiKeyModel> list();
}
