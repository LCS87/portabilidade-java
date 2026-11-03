package com.portabilidade.infrastructure.batch;

import com.portabilidade.application.usecase.SubmitBatchUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registro em memória dos jobs de batch.
 *
 * <p>Este adaptador implementa apenas o port {@link SubmitBatchUseCase.JobRegistry}.
 * A execução fica em {@link LocalBatchExecutor} (feature flag desligada) ou em
 * {@link QueuedBatchExecutor} (flag ligada), evitando dois beans do mesmo port.</p>
 *
 * <p>Jobs terminais e seus CSVs são removidos após {@code app.batch.ttl-minutes}
 * (limpeza periódica), evitando crescimento indefinido de memória e disco.</p>
 */
@Component
public class InMemoryBatchJobStore implements SubmitBatchUseCase.JobRegistry {

    private static final Logger log = LoggerFactory.getLogger(InMemoryBatchJobStore.class);

    private final Map<String, BatchJob> jobs = new ConcurrentHashMap<>();
    private final Duration ttl;

    public InMemoryBatchJobStore(@Value("${app.batch.ttl-minutes:1440}") long ttlMinutes) {
        this.ttl = Duration.ofMinutes(Math.max(0, ttlMinutes));
    }

    @Override
    public Optional<BatchJob> find(String id) {
        return Optional.ofNullable(jobs.get(id));
    }

    @Override
    public boolean delete(String id) {
        BatchJob removed = jobs.remove(id);
        if (removed == null) {
            return false;
        }
        deleteResult(removed);
        return true;
    }

    /** Usado pelos executores: registra um job já conhecido antes de executá-lo. */
    public void register(BatchJob job) {
        jobs.put(job.getId(), job);
    }

    /** Remove jobs terminais antigos e seus arquivos de resultado. */
    @Scheduled(fixedDelayString = "${app.batch.cleanup-interval-ms:600000}")
    public void cleanupExpired() {
        Instant cutoff = Instant.now().minus(ttl);
        int removed = 0;
        for (Map.Entry<String, BatchJob> entry : jobs.entrySet()) {
            BatchJob job = entry.getValue();
            if (job.isTerminal() && job.getUpdatedAt().isBefore(cutoff)
                    && jobs.remove(entry.getKey(), job)) {
                deleteResult(job);
                removed++;
            }
        }
        if (removed > 0) {
            log.info("Limpeza de jobs: {} job(s) expirado(s) removido(s)", removed);
        }
    }

    private static void deleteResult(BatchJob job) {
        String path = job.getResultPath();
        if (path == null || path.isBlank()) {
            return;
        }
        try {
            Files.deleteIfExists(Path.of(path));
        } catch (IOException | RuntimeException e) {
            log.warn("Falha ao remover resultado do job {}: {}", job.getId(), e.getMessage());
        }
    }
}
