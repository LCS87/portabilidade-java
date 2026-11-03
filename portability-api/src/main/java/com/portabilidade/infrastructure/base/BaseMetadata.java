package com.portabilidade.infrastructure.base;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;

/**
 * Metadados operacionais da base DuckDB. O arquivo sidecar é gerado no
 * provisionamento (ex.: {@code scripts/base-metadata.ps1}) e exposto em
 * {@code /actuator/info} para auditoria e rollback.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BaseMetadata(
        String version,
        String dataAns,
        String checksumSha256,
        Instant updatedAt,
        String source,
        Long recordCount) {
}
