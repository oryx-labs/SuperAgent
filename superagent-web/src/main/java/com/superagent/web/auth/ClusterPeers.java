package com.superagent.web.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** The headers one router of the cluster uses to pass a signed-in user's request on to another. */
final class ClusterPeers {

    /** The deployment's cluster secret: what makes the other headers believable. */
    static final String SECRET = "X-SuperAgent-Cluster";
    static final String USER = "X-SuperAgent-Forwarded-User";
    static final String COMPANY = "X-SuperAgent-Forwarded-Company";

    private ClusterPeers() {
    }

    static boolean secretMatches(String configured, String given) {
        if (configured == null || configured.isBlank() || given == null || given.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(configured.strip().getBytes(StandardCharsets.UTF_8),
                given.strip().getBytes(StandardCharsets.UTF_8));
    }
}
