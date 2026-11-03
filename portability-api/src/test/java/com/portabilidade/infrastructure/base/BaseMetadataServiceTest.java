package com.portabilidade.infrastructure.base;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.actuate.info.Info;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class BaseMetadataServiceTest {

    @TempDir
    Path tmp;

    private ObjectMapper mapper() {
        return new ObjectMapper().registerModule(new JavaTimeModule());
    }

    @Test
    @DisplayName("Metadados: lê sidecar válido")
    void loadsValidMetadata() throws Exception {
        Path db = tmp.resolve("portabilidade.duckdb");
        Files.writeString(db, "fake");
        Path meta = Path.of(db + ".metadata.json");
        Files.writeString(meta, """
                {
                  "version": "2026-11-01",
                  "dataAns": "2026-11-01",
                  "checksumSha256": "abc123",
                  "updatedAt": "2026-11-03T12:00:00Z",
                  "source": "ans",
                  "recordCount": 55900000
                }
                """);

        BaseMetadataService service = new BaseMetadataService(
                tmp.toString(), db.toString(), "", mapper());

        BaseMetadata metadata = service.load().orElseThrow();
        assertEquals("2026-11-01", metadata.version());
        assertEquals("abc123", metadata.checksumSha256());
        assertEquals(55_900_000L, metadata.recordCount());
        assertEquals(meta, service.metadataPath());
    }

    @Test
    @DisplayName("Metadados: sidecar ausente não quebra a API")
    void missingMetadataIsEmpty() {
        BaseMetadataService service = new BaseMetadataService(
                tmp.toString(), tmp.resolve("nao-existe.duckdb").toString(), "", mapper());
        assertTrue(service.load().isEmpty());
    }

    @Test
    @DisplayName("Metadados: JSON inválido é ignorado com log")
    void invalidMetadataIsEmpty() throws Exception {
        Path db = tmp.resolve("portabilidade.duckdb");
        Files.writeString(db, "fake");
        Files.writeString(Path.of(db + ".metadata.json"), "{ not-json");

        BaseMetadataService service = new BaseMetadataService(
                tmp.toString(), db.toString(), "", mapper());
        assertTrue(service.load().isEmpty());
    }

    @Test
    @DisplayName("Info: contribui com a seção base quando o sidecar existe")
    void infoContributorAddsBaseSection() throws Exception {
        Path db = tmp.resolve("portabilidade.duckdb");
        Files.writeString(db, "fake");
        Files.writeString(Path.of(db + ".metadata.json"), """
                {"version":"v1","dataAns":"2026-11-01","checksumSha256":"abc",
                 "updatedAt":"2026-11-03T12:00:00Z","source":"ans","recordCount":1}
                """);

        BaseMetadataService service = new BaseMetadataService(
                tmp.toString(), db.toString(), "", mapper());
        Info.Builder builder = new Info.Builder();
        new BaseInfoConfig().baseInfoContributor(service).contribute(builder);

        assertTrue(builder.build().getDetails().containsKey("base"));
    }
}
