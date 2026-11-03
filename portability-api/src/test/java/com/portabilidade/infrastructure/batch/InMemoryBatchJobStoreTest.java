package com.portabilidade.infrastructure.batch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryBatchJobStoreTest {

    @TempDir
    Path tmp;

    @Test
    void cleanupRemovesExpiredTerminalJobAndResultFile() throws Exception {
        Path result = tmp.resolve("result.csv");
        Files.writeString(result, "telefone\n11999999999\n");

        InMemoryBatchJobStore store = new InMemoryBatchJobStore(0);
        BatchJob job = new BatchJob("job-1", "entrada.csv");
        job.setResultPath(result.toString());
        job.setStatus(BatchJob.Status.COMPLETED);
        store.register(job);

        Thread.sleep(5);
        store.cleanupExpired();

        assertTrue(store.find("job-1").isEmpty());
        assertFalse(Files.exists(result));
    }

    @Test
    void cleanupKeepsRunningJob() {
        InMemoryBatchJobStore store = new InMemoryBatchJobStore(0);
        BatchJob job = new BatchJob("job-2", "entrada.csv");
        job.setStatus(BatchJob.Status.RUNNING);
        store.register(job);

        store.cleanupExpired();

        assertTrue(store.find("job-2").isPresent());
    }

    @Test
    void deleteUnknownReturnsFalse() {
        assertFalse(new InMemoryBatchJobStore(60).delete("nao-existe"));
    }
}
