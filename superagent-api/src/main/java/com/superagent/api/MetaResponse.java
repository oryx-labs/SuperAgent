package com.superagent.api;

import java.io.Serializable;

/**
 * Payload of {@code GET /api/v1/meta}.
 *
 * @param name    platform name
 * @param status  liveness marker, {@code up} when the process is serving
 * @param version build version, or {@code unknown}
 * @param maxUploadMb largest single file (MB) an upload accepts, for Files and message attachments alike
 */
public record MetaResponse(String name, String status, String version, int maxUploadMb) implements Serializable {
}
