package com.portabilidade.infrastructure.health;

import com.portabilidade.application.config.AppPaths;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Verifica se a base DuckDB configurada existe e é legível.
 *
 * <p>Em dev/testes a base pode não estar presente; nesse caso o health fica UP
 * com detalhe "not_configured" (a API ainda responde, usando fallback de
 * prefixo). Em produção, configure {@code HEALTH_DUCKDB_REQUIRED=true} para
 * falhar o readiness quando a base sumir.</p>
 */
@Component
public class DuckDbHealthIndicator implements HealthIndicator {

    private final String path;
    private final boolean required;

    public DuckDbHealthIndicator(
            @Value("${app.data.base-dir:${user.dir}}") String baseDir,
            @Value("${app.data.duckdb-path:#{null}}") String duckdbPath,
            @Value("${app.health.duckdb.required:false}") boolean required) {
        this.path = duckdbPath != null ? duckdbPath : new AppPaths(baseDir).getDuckDbPath();
        this.required = required;
    }

    @Override
    public Health health() {
        Path db = Path.of(path);
        if (!Files.exists(db)) {
            if (required) {
                return Health.down()
                        .withDetail("reason", "base DuckDB ausente")
                        .withDetail("file", db.getFileName().toString())
                        .build();
            }
            return Health.up()
                    .withDetail("status", "not_configured")
                    .withDetail("file", db.getFileName().toString())
                    .build();
        }
        if (!Files.isReadable(db)) {
            return Health.down()
                    .withDetail("reason", "base DuckDB sem permissao de leitura")
                    .withDetail("file", db.getFileName().toString())
                    .build();
        }
        return Health.up()
                .withDetail("file", db.getFileName().toString())
                .build();
    }
}
