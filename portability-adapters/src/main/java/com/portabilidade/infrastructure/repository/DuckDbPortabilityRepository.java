package com.portabilidade.infrastructure.repository;

import com.portabilidade.domain.exception.DataLoadingException;
import com.portabilidade.service.resolver.PortabilityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Implementação de PortabilityRepository usando DuckDB JDBC.
 *
 * Otimizações da Fase 1 (PLANO_MELHORIAS):
 *  - Pool de conexões read-only reutilizáveis (lazy, liberado em
 *    {@link #close()}) — não abre/fecha o banco a cada lote e permite
 *    consultas concorrentes no mesmo processo.
 *  - Consulta via staging table + JOIN (sem IN (?×N)) — determinística e
 *    eficiente para lotes grandes (hash-join no planner do DuckDB).
 *  - Carga do lote via COPY de CSV temporário: benchmark com 100k números
 *    mostrou 163 ms (COPY) vs 21.324 ms (addBatch do driver) — ~130x mais
 *    rápido; o addBatch do DuckDB JDBC é patologicamente lento.
 *  - CREATE INDEX apenas em bases graváveis (step de provisionamento/ingest);
 *    em produção a base read-only já vem indexada e a query path não escreve.
 *  - Concorrência: cada conexão tem sua própria temp table; o pool limita o
 *    paralelismo e evita oversubscription. Em modo writable o pool é 1.
 *
 * A tabela esperada no DuckDB tem pelo menos as colunas:
 *   telefone BIGINT, rn1 VARCHAR
 */
public class DuckDbPortabilityRepository implements PortabilityRepository, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DuckDbPortabilityRepository.class);
    private static final int BATCH_SIZE = 50_000;

    private final String dbPath;
    private final boolean writable; // true apenas em fixtures/provisionamento
    private final boolean legacyMobileFallback;
    private final int poolSize;
    private final BlockingQueue<Connection> pool;
    private final Set<Connection> allConnections = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public DuckDbPortabilityRepository(String dbPath) {
        this(dbPath, false, true, defaultPoolSize());
    }

    /** @param writable abre a base para escrita (cria índice idempotente). Producao usa false (read-only). */
    public DuckDbPortabilityRepository(String dbPath, boolean writable) {
        this(dbPath, writable, true, defaultPoolSize());
    }

    /**
     * @param legacyMobileFallback tenta a forma antiga de 10 dígitos quando um
     *        celular de 11 dígitos não é encontrado. Pode gerar falso positivo
     *        (colidir com um fixo real); desligue em bases novas.
     */
    public DuckDbPortabilityRepository(String dbPath, boolean writable, boolean legacyMobileFallback) {
        this(dbPath, writable, legacyMobileFallback, defaultPoolSize());
    }

    /**
     * @param poolSize número de conexões read-only reutilizáveis. Em modo
     *        writable o pool é forçado a 1 (DuckDB não suporta múltiplos
     *        writers no mesmo arquivo).
     */
    public DuckDbPortabilityRepository(String dbPath, boolean writable,
                                       boolean legacyMobileFallback, int poolSize) {
        this.dbPath = dbPath;
        this.writable = writable;
        this.legacyMobileFallback = legacyMobileFallback;
        this.poolSize = writable ? 1 : (poolSize > 0 ? poolSize : defaultPoolSize());
        this.pool = new ArrayBlockingQueue<>(this.poolSize);
    }

    private static int defaultPoolSize() {
        return Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));
    }

    /**
     * Abre uma conexão. Em produção ({@code writable=false}) usa
     * {@code access_mode=read_only}: evita lock de escrita e permite várias
     * conexões de leitura no mesmo processo.
     */
    private Connection openConnection() {
        try {
            Properties props = new Properties();
            props.setProperty("access_mode", writable ? "read_write" : "read_only");
            Connection c = DriverManager.getConnection("jdbc:duckdb:" + dbPath, props);
            try (Statement st = c.createStatement()) {
                // Em container com rootfs read-only, o spill do DuckDB precisa
                // de um diretório gravável (montamos /tmp como emptyDir).
                try {
                    Path tempDir = Path.of(System.getProperty("java.io.tmpdir"), "duckdb-temp");
                    Files.createDirectories(tempDir);
                    String sqlPath = tempDir.toAbsolutePath().toString().replace("'", "''");
                    st.execute("PRAGMA temp_directory='" + sqlPath + "'");
                } catch (IOException e) {
                    log.warn("Não foi possível configurar temp_directory do DuckDB: {}", e.getMessage());
                }
                // Com pool > 1, evita oversubscription de CPU por conexão.
                st.execute("PRAGMA threads=" + (poolSize > 1 ? 1 : 4));
                if (writable) {
                    ensureIndex(st);
                }
            }
            return c;
        } catch (SQLException e) {
            throw new DataLoadingException("Erro ao abrir DuckDB em: " + dbPath, e);
        }
    }

    /** Empresta uma conexão do pool, criando até {@link #poolSize} conexões. */
    private Connection borrowConnection() {
        if (closed) {
            throw new DataLoadingException("DuckDB já foi fechado: " + dbPath);
        }
        Connection c = pool.poll();
        if (c != null) {
            return c;
        }
        synchronized (this) {
            if (closed) {
                throw new DataLoadingException("DuckDB já foi fechado: " + dbPath);
            }
            if (allConnections.size() < poolSize) {
                c = openConnection();
                allConnections.add(c);
                return c;
            }
        }
        try {
            c = pool.poll(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DataLoadingException("Interrompido aguardando conexão DuckDB", e);
        }
        if (c == null) {
            throw new DataLoadingException("Timeout aguardando conexão DuckDB em: " + dbPath);
        }
        return c;
    }

    private void releaseConnection(Connection c) {
        if (c == null) return;
        if (closed || !pool.offer(c)) {
            allConnections.remove(c);
            closeQuietly(c);
        }
    }

    private void invalidateConnection(Connection c) {
        if (c == null) return;
        allConnections.remove(c);
        closeQuietly(c);
    }

    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException e) {
            log.debug("Falha ao fechar conexão DuckDB: {}", e.getMessage());
        }
    }

    /**
     * Índice idempotente executado no provisionamento da base (ou fixtures de
     * teste). Em produção a base é lida read-only e o índice já existe — a
     * query path nunca tenta escrevê-lo.
     */
    private void ensureIndex(Statement stmt) {
        try {
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_port_telefone ON portabilidade(telefone)");
        } catch (SQLException idxEx) {
            log.debug("Não foi possível criar índice (índice existente ou limitação da base): {}",
                    idxEx.getMessage());
        }
    }

    @Override
    public Map<Long, String> findOperatorsByPhoneNumbers(List<Long> numbers) {
        if (numbers == null || numbers.isEmpty()) return Collections.emptyMap();

        Map<Long, String> result = new HashMap<>();
        Connection c = borrowConnection();
        boolean success = false;

        try {
            List<List<Long>> batches = partition(numbers, BATCH_SIZE);
            log.debug("Consultando DuckDB em {} lote(s) de até {} números", batches.size(), BATCH_SIZE);

            for (List<Long> batch : batches) {
                result.putAll(queryBatch(c, batch));
            }

            // Fallback opcional: celulares de 11 dígitos que não foram achados
            // diretamente podem estar na base na forma antiga de 10 dígitos.
            // Isso é ambíguo com fixos reais; por isso é configurável.
            if (legacyMobileFallback) {
                Map<Long, Long> fixedToOriginal = new HashMap<>();
                for (Long n : numbers) {
                    if (result.containsKey(n)) continue;
                    String s = n.toString();
                    if (s.length() != 11 || s.charAt(2) != '9') continue;
                    long fixed10 = Long.parseLong(s.substring(0, 2) + s.substring(3));
                    fixedToOriginal.putIfAbsent(fixed10, n);
                }
                if (!fixedToOriginal.isEmpty()) {
                    Map<Long, String> fixedResult = queryBatch(c, List.copyOf(fixedToOriginal.keySet()));
                    for (Map.Entry<Long, String> e : fixedResult.entrySet()) {
                        Long original = fixedToOriginal.get(e.getKey());
                        if (original != null) {
                            result.putIfAbsent(original, e.getValue());
                        }
                    }
                }
            }
            success = true;

        } catch (SQLException | IOException e) {
            throw new DataLoadingException("Erro ao consultar DuckDB em: " + dbPath, e);
        } finally {
            if (success) {
                releaseConnection(c);
            } else {
                invalidateConnection(c);
            }
        }

        return result;
    }

    /**
     * Consulta um lote via staging table + JOIN, carregando os números com COPY
     * de um CSV temporário (benchmark Fase 1: ~130x mais rápido que addBatch).
     */
    private Map<Long, String> queryBatch(Connection c, List<Long> batch) throws SQLException, IOException {
        Map<Long, String> batchResult = new HashMap<>();
        if (batch.isEmpty()) return batchResult;

        Path csvFile = Files.createTempFile("portability_query_", ".csv");
        try {
            try (BufferedWriter w = Files.newBufferedWriter(csvFile, StandardCharsets.UTF_8)) {
                StringBuilder sb = new StringBuilder(16);
                for (long phone : batch) {
                    sb.setLength(0);
                    w.write(sb.append(phone).append('\n').toString());
                }
            }

            try (Statement st = c.createStatement()) {
                st.execute("DROP TABLE IF EXISTS tmp_query_batch");
                st.execute("CREATE TEMPORARY TABLE tmp_query_batch (telefone BIGINT)");
                st.execute("COPY tmp_query_batch FROM '" + csvFile.toAbsolutePath()
                        + "' (FORMAT csv, HEADER false)");
            }

            String joinSql = """
                    SELECT q.telefone AS telefone, p.rn1 AS rn1
                    FROM tmp_query_batch q
                    JOIN portabilidade p ON p.telefone = q.telefone
                    """;
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery(joinSql)) {
                while (rs.next()) {
                    long telefone = rs.getLong("telefone");
                    String rn1 = rs.getString("rn1");
                    if (rn1 != null && !rn1.isBlank()) {
                        batchResult.putIfAbsent(telefone, rn1.trim());
                    }
                }
            }
        } finally {
            try (Statement st = c.createStatement()) {
                st.execute("DROP TABLE IF EXISTS tmp_query_batch");
            } catch (SQLException cleanupEx) {
                log.debug("Falha ao remover tmp_query_batch: {}", cleanupEx.getMessage());
            }
            Files.deleteIfExists(csvFile);
        }

        return batchResult;
    }

    @Override
    public synchronized void close() {
        closed = true;
        pool.clear();
        for (Connection c : allConnections) {
            closeQuietly(c);
        }
        allConnections.clear();
    }

    /** Particiona uma lista em sublistas de tamanho máximo. */
    private static <T> List<List<T>> partition(List<T> list, int size) {
        List<List<T>> partitions = new ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            partitions.add(list.subList(i, Math.min(i + size, list.size())));
        }
        return partitions;
    }
}
