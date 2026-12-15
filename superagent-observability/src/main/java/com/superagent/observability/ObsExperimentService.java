package com.superagent.observability;

import com.superagent.core.observability.ObsExperimentConfig;
import com.superagent.core.observability.ObsExperimentStore;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** Stateless 50/50 assignment; callers tag spans with the key and the returned variant. */
@Service
public class ObsExperimentService {

    private ObsExperimentStore store; // null in tests / when experiments are off

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStore(ObsExperimentStore store) {
        this.store = store;
    }

    public ObsExperimentConfig config() {
        return store == null ? ObsExperimentConfig.disabled()
                : store.config().orElseGet(ObsExperimentConfig::disabled);
    }

    public ObsExperimentConfig update(ObsExperimentConfig config) {
        if (store != null) {
            store.saveConfig(config);
        }
        return config;
    }

    public String assign(String key, String unit) {
        int hash = Objects.hash(key, unit);
        hash ^= hash >>> 16;
        return Math.floorMod(hash, 2) == 0 ? "a" : "b";
    }
}
