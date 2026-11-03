package com.portabilidade.infrastructure.base;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.portabilidade.application.config.AppPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Lê o sidecar de metadados da base ({@code <duckdb>.metadata.json}).
 *
 * <p>A ausência do sidecar não derruba a API: o endpoint de info simplesmente
 * não mostra a seção {@code base}. Em produção, gere o arquivo no pipeline de
 * atualização para permitir auditoria de versão/data ANS e rollback.</p>
 */
@Service
public class BaseMetadataService {

    private static final Logger log = LoggerFactory.getLogger(BaseMetadataService.class);

    private final Path metadataPath;
    private final ObjectMapper mapper;

    public BaseMetadataService(
            @Value("${app.data.base-dir:${user.dir}}") String baseDir,
            @Value("${app.data.duckdb-path:}") String duckdbPath,
            @Value("${app.data.base-metadata-path:}") String metadataPath,
            ObjectMapper mapper) {
        String db = duckdbPath == null || duckdbPath.isBlank()
                ? new AppPaths(baseDir).getDuckDbPath()
                : duckdbPath;
        this.metadataPath = metadataPath == null || metadataPath.isBlank()
                ? Path.of(db + ".metadata.json")
                : Path.of(metadataPath);
        this.mapper = mapper;
    }

    public Optional<BaseMetadata> load() {
        if (!Files.isRegularFile(metadataPath)) {
            return Optional.empty();
        }
        try {
            return Optional.of(mapper.readValue(metadataPath.toFile(), BaseMetadata.class));
        } catch (IOException e) {
            log.warn("Metadados da base inválidos em {}: {}", metadataPath, e.getMessage());
            return Optional.empty();
        }
    }

    public Path metadataPath() {
        return metadataPath;
    }
}
