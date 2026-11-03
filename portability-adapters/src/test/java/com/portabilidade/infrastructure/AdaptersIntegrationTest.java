package com.portabilidade.infrastructure;

import com.portabilidade.infrastructure.file.CsvInputReader;
import com.portabilidade.infrastructure.file.FileScanner;
import com.portabilidade.infrastructure.loader.CsvOperatorLoader;
import com.portabilidade.infrastructure.loader.JsonPrefixMapLoader;
import com.portabilidade.infrastructure.output.CsvOutputWriter;
import com.portabilidade.infrastructure.repository.DuckDbPortabilityRepository;
import com.portabilidade.infrastructure.resolver.JsonPrefixResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Testes de integração dos adapters (DuckDB, CSV, JSON)")
class AdaptersIntegrationTest {

    @TempDir
    Path tmp;

    // ---------- DuckDB ----------

    @Test
    @DisplayName("DuckDB: encontra rn1 por telefone e faz fallback 11d→10d")
    void duckDbLookupAndFixedFallback() throws Exception {
        Path db = tmp.resolve("portabilidade.duckdb");
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:" + db)) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE portabilidade (telefone BIGINT, rn1 VARCHAR)");
                // IMPORTANTE: DuckDB trata "--" como início de comentário até o fim da LINHA.
                // Os comentários precisam ir em linhas separadas; no meio de um INSERT com
                // múltiplos VALUES eles "engolem" a linha seguinte e corrompem os dados.
                st.execute("""
                        INSERT INTO portabilidade VALUES
                        (1133334444, '55321'),    -- fixo 10d: fallback do 11d 11933334444
                        (21912345678, '12345'),   -- celular direto
                        (31999999999, '')         -- rn1 vazio → deve ser ignorado
                        """);
            }

        }

        try (var repo = new DuckDbPortabilityRepository(db.toString())) {
            Map<Long, String> result = repo.findOperatorsByPhoneNumbers(
                    List.of(11933334444L, 21912345678L, 31999999999L, 4188888888L));

            assertEquals("55321", result.get(11933334444L), "fallback 11d→10d deve mapear de volta");
            assertEquals("12345", result.get(21912345678L));
            assertFalse(result.containsKey(31999999999L), "rn1 em branco deve ser descartado");
            assertFalse(result.containsKey(4188888888L));
        }
    }

    @Test
    @DisplayName("DuckDB: fallback legado 11d→10d pode ser desligado (evita falso positivo)")
    void duckDbLegacyFallbackCanBeDisabled() throws Exception {
        Path db = tmp.resolve("sem-fallback.duckdb");
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:" + db)) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE portabilidade (telefone BIGINT, rn1 VARCHAR)");
                st.execute("INSERT INTO portabilidade VALUES (1133334444, '55321')");
            }
        }

        try (var repo = new DuckDbPortabilityRepository(db.toString(), false, false)) {
            Map<Long, String> result = repo.findOperatorsByPhoneNumbers(List.of(11933334444L));
            assertFalse(result.containsKey(11933334444L),
                    "com fallback desligado o celular de 11d não pode casar com o fixo de 10d");
        }
    }

    @Test
    @DisplayName("DuckDB: pool read-only suporta consultas concorrentes")
    void duckDbConcurrentReadOnlyPool() throws Exception {
        Path db = tmp.resolve("concorrente.duckdb");
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:" + db)) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE portabilidade (telefone BIGINT, rn1 VARCHAR)");
                st.execute("INSERT INTO portabilidade VALUES (11999999999, 'VIVO')");
            }
        }

        try (var repo = new DuckDbPortabilityRepository(db.toString(), false, true, 4);
             ExecutorService workers = Executors.newFixedThreadPool(8)) {
            List<Future<Map<Long, String>>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 16; i++) {
                futures.add(workers.submit(() -> repo.findOperatorsByPhoneNumbers(
                        List.of(11999999999L, 11888888888L))));
            }
            for (Future<Map<Long, String>> future : futures) {
                Map<Long, String> result = future.get(30, TimeUnit.SECONDS);
                assertEquals("VIVO", result.get(11999999999L));
                assertFalse(result.containsKey(11888888888L));
            }
        }
    }

    @Test
    @DisplayName("DuckDB: entrada null/vazia retorna mapa vazio sem abrir conexão")
    void duckDbEmptyInput() {
        var repo = new DuckDbPortabilityRepository("/caminho/inexistente.db");
        assertTrue(repo.findOperatorsByPhoneNumbers(null).isEmpty());
        assertTrue(repo.findOperatorsByPhoneNumbers(List.of()).isEmpty());
    }

    @Test
    @DisplayName("DuckDB: lote grande via staging+JOIN com deduplicação e performance (Fase 1)")
    void duckDbLargeBatchStagingJoin() throws Exception {
        Path db = tmp.resolve("grande.duckdb");
        int baseRows = 20_000;
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:" + db)) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE portabilidade (telefone BIGINT, rn1 VARCHAR)");
                StringBuilder sb = new StringBuilder("INSERT INTO portabilidade VALUES ");
                for (int i = 0; i < baseRows; i++) {
                    if (i > 0) sb.append(',');
                    sb.append("(11").append(String.format("%09d", i)).append(", 'R")
                      .append(i % 7).append("')");
                }
                st.execute(sb.toString());
            }
        }

        long t0 = System.nanoTime();
        try (var repo = new DuckDbPortabilityRepository(db.toString(), true)) {
            // 3x o tamanho da base, com muitas duplicatas — deve consultar uma vez
            // por lote e deduplicar internamente (staging table não explode).
            List<Long> query = new java.util.ArrayList<>();
            for (int rep = 0; rep < 3; rep++) {
                for (int i = -1_000; i < baseRows + 1_000; i++) {
                    query.add(11000000000L + Math.max(0, Math.min(i, baseRows - 1)));
                }
            }
            Map<Long, String> result = repo.findOperatorsByPhoneNumbers(query);

            long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
            assertEquals(baseRows, result.size(), "todas as linhas da base encontradas");
            assertEquals("R0", result.get(11000000000L));
            assertEquals("R6", result.get(11000000006L));
            assertTrue(elapsedMs < 15_000,
                    "lote de " + query.size() + " números levou " + elapsedMs + " ms (esperado < 15s)");
        }
    }

    // ---------- CsvInputReader ----------

    @Test
    @DisplayName("CsvInputReader: detecta separador ';', mapeia alias 'CELULAR' → telefone")
    void csvReaderSeparatorAndAlias() throws Exception {
        Path file = tmp.resolve("entrada.csv");
        Files.writeString(file, "CELULAR;NOME\n(11) 98765-4321;João\n21912345678;Maria\n",
                StandardCharsets.UTF_8);

        List<Map<String, String>> rows = new CsvInputReader().read(file.toString());
        assertEquals(2, rows.size());
        assertEquals("(11) 98765-4321", rows.get(0).get("telefone"));
        assertEquals("João", rows.get(0).get("nome"));
        assertEquals("Maria", rows.get(1).get("nome"));
    }

    @Test
    @DisplayName("CsvInputReader: RFC 4180 com aspas, separador e quebra de linha dentro do campo")
    void csvReaderQuotedFields() throws Exception {
        Path file = tmp.resolve("aspas.csv");
        Files.writeString(file, "telefone;nome;obs\n"
                + "11987654321;\"Silva; João\";\"linha 1\nlinha 2\"\n", StandardCharsets.UTF_8);

        List<Map<String, String>> rows = new CsvInputReader().read(file.toString());
        assertEquals(1, rows.size());
        assertEquals("Silva; João", rows.get(0).get("nome"));
        assertEquals("linha 1\nlinha 2", rows.get(0).get("obs"));
    }

    @Test
    @DisplayName("CsvInputReader: alias exato (numero_pedido NÃO vira telefone) e acento normalizado")
    void csvReaderExactAliases() throws Exception {
        Path file = tmp.resolve("aliases.csv");
        Files.writeString(file, "NÚMERO;numero_pedido;NOME\n11987654321;999;João\n",
                StandardCharsets.UTF_8);

        List<Map<String, String>> rows = new CsvInputReader().read(file.toString());
        assertEquals("11987654321", rows.get(0).get("telefone"));
        assertEquals("999", rows.get(0).get("numero_pedido"));
    }

    @Test
    @DisplayName("CsvInputReader: fallback ISO-8859-1 e headers duplicados recebem sufixo")
    void csvReaderLatin1AndDuplicateHeaders() throws Exception {
        Path file = tmp.resolve("latin1.csv");
        Files.write(file, "telefone;nome;nome\n11987654321;João;Maria\n"
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));

        List<Map<String, String>> rows = new CsvInputReader().read(file.toString());
        assertEquals("João", rows.get(0).get("nome"));
        assertEquals("Maria", rows.get(0).get("nome_2"));
    }

    @Test
    @DisplayName("CsvInputReader: arquivo inexistente → DataLoadingException")
    void csvReaderMissingFile() {
        var reader = new CsvInputReader();
        assertThrows(com.portabilidade.domain.exception.DataLoadingException.class,
                () -> reader.read(tmp.resolve("nao-existe.csv").toString()));
    }

    @Test
    @DisplayName("CsvInputReader: supports só aceita .csv")
    void csvReaderSupports() {
        var reader = new CsvInputReader();
        assertTrue(reader.supports("a.csv"));
        assertTrue(reader.supports("A.CSV"));
        assertFalse(reader.supports("a.xlsx"));
        assertFalse(reader.supports(null));
    }

    // ---------- FileScanner ----------

    @Test
    @DisplayName("FileScanner: lista apenas .csv/.xlsx; diretório inexistente → vazio")
    void fileScanner() throws Exception {
        Files.writeString(tmp.resolve("a.csv"), "telefone\n");
        Files.writeString(tmp.resolve("b.xlsx"), "x");
        Files.writeString(tmp.resolve("ignore.txt"), "x");
        Files.createDirectory(tmp.resolve("sub.csv")); // diretório não deve entrar

        List<String> found = new FileScanner().scan(tmp.toString());
        assertEquals(2, found.size());
        assertTrue(found.stream().anyMatch(s -> s.endsWith("a.csv")));
        assertTrue(found.stream().anyMatch(s -> s.endsWith("b.xlsx")));

        assertTrue(new FileScanner().scan(tmp.resolve("nope").toString()).isEmpty());
    }

    // ---------- CsvOutputWriter ----------

    @Test
    @DisplayName("CsvOutputWriter: gera FINAL_*.csv com colunas enriquecidas; vazio → null")
    void csvOutputWriter() throws Exception {
        Path outDir = tmp.resolve("saida");
        var writer = new CsvOutputWriter();

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("telefone", "11987654321");
        row.put("operadora", "CLARO");
        row.put("fonte_consulta", "portabilidade");

        String generated = writer.write(List.of(row), "exemplo.csv", outDir.toString());
        assertNotNull(generated);
        Path output = Path.of(generated);
        assertTrue(output.getFileName().toString().startsWith("FINAL_"));
        assertTrue(output.getFileName().toString().endsWith("_exemplo.csv"));

        String content = Files.readString(output, StandardCharsets.UTF_8);
        assertTrue(content.contains("telefone"));
        assertTrue(content.replace(';', ',').contains("CLARO"));
        assertNull(writer.write(List.of(), "vazio", outDir.toString()));
    }

    @Test
    @DisplayName("CsvOutputWriter: escapa aspas/quebra de linha e neutraliza fórmula de planilha")
    void csvOutputWriterEscapesAndNeutralizesFormula() throws Exception {
        Path outDir = tmp.resolve("saida-segura");
        Path output = outDir.resolve("saida.csv");
        Files.createDirectories(outDir);
        try (var writer = new CsvOutputWriter.StreamingCsvWriter(output, false, ',')) {
            writer.writeHeader(List.of("telefone", "operadora"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("telefone", "+55 (11) 99999-9999");
            row.put("operadora", "=HYPERLINK(\"http://evil\",\"clique\")");
            writer.writeRow(row);
        }

        String content = Files.readString(output, StandardCharsets.UTF_8);
        assertTrue(content.contains("+55 (11) 99999-9999"), "telefone com +55 não deve ser alterado");
        assertTrue(content.contains("\"'=HYPERLINK(\"\"http://evil\"\",\"\"clique\"\")\""),
                "fórmula deve ser prefixada com apóstrofo e escapada");
    }

    // ---------- Loaders / Resolver ----------

    @Test
    @DisplayName("JsonPrefixMapLoader + JsonPrefixResolver: resolve prefixo 7d e fallback fixo")
    void jsonPrefixEndToEnd() throws Exception {
        Path json = tmp.resolve("prefixos.json");
        Files.writeString(json, """
                {
                  "1198765": {"operadora": "claro", "rn1": "55321", "qtd": 10},
                  "2191234": {"operadora": "VIVO", "rn1": "12345", "qtd": 5}
                }""");

        Map<String, String> map = new JsonPrefixMapLoader().load(json.toString());
        assertEquals(2, map.size());
        assertEquals("CLARO", map.get("1198765"), "normalizado para maiúsculas");

        var resolver = new JsonPrefixResolver(map);
        assertEquals("CLARO", resolver.resolve("11987654321"));
        // fixo 10d → candidato 11d "2191234..." deve casar
        assertEquals("VIVO", resolver.resolve("2112345678"));
        assertNull(resolver.resolve("41123456789"));
        assertNull(resolver.resolve("12345")); // < 7 dígitos
        assertNull(resolver.resolve(null));

        // loader tolera arquivo inexistente
        assertTrue(new JsonPrefixMapLoader().load(tmp.resolve("nope.json").toString()).isEmpty());
    }

    @Test
    @DisplayName("CsvOperatorLoader: carrega mapa rn1 → nome do CSV")
    void csvOperatorLoader() throws Exception {
        Path csv = tmp.resolve("operadoras.csv");
        Files.writeString(csv, "rn1,nome\n55321,CLARO\n12345,VIVO\n", StandardCharsets.UTF_8);

        Map<String, String> dict = new CsvOperatorLoader().load(csv.toString());
        assertEquals("CLARO", dict.get("55321"));
        assertEquals("VIVO", dict.get("12345"));
    }
}
