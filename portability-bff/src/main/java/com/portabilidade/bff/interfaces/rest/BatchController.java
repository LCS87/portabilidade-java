package com.portabilidade.bff.interfaces.rest;

import com.portabilidade.bff.application.BatchService;
import com.portabilidade.bff.application.BatchStatus;
import com.portabilidade.bff.application.BatchSubmission;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;

/** Endpoints da tela de upload/batch: submit, progresso (SSE + polling) e download. */
@RestController
@RequestMapping("/bff/v1/batch")
public class BatchController {

    private static final int MAX_UPLOAD_BYTES = 50 * 1024 * 1024; // 50 MB

    private final BatchService batchService;

    public BatchController(BatchService batchService) {
        this.batchService = batchService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<BatchSubmission> submit(@RequestPart("arquivo") FilePart file) {
        return readAll(file).flatMap(content ->
                batchService.submit(content, file.filename()));
    }

    /** SSE: primeira emissão imediata e depois a cada 2s até COMPLETED/FAILED. */
    @GetMapping(value = "/{id}/progresso", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<BatchStatus> progresso(@PathVariable String id) {
        return batchService.monitor(id);
    }

    /** Polling simples: uma leitura imediata do status. */
    @GetMapping("/{id}")
    public Mono<BatchStatus> status(@PathVariable String id) {
        return batchService.status(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public Mono<Void> delete(@PathVariable String id) {
        return batchService.delete(id);
    }

    @GetMapping("/{id}/resultado")
    public Mono<ResponseEntity<byte[]>> resultado(@PathVariable String id) {
        return batchService.download(id).map(bytes -> ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"resultado_portabilidade.csv\"")
                .body(bytes));
    }

    /**
     * Bufferiza uma única vez (ByteArrayOutputStream) em vez de concatenar
     * arrays a cada chunk — evita custo O(n²) em uploads grandes.
     */
    private static Mono<byte[]> readAll(FilePart file) {
        return file.content()
                .collect(ByteArrayOutputStream::new, (out, buffer) -> {
                    try {
                        int length = buffer.readableByteCount();
                        if (out.size() + length > MAX_UPLOAD_BYTES) {
                            throw new IllegalArgumentException("arquivo excede 50 MB");
                        }
                        byte[] dst = new byte[length];
                        buffer.toByteBuffer().get(dst);
                        out.write(dst, 0, dst.length);
                    } finally {
                        DataBufferUtils.release(buffer);
                    }
                })
                .map(ByteArrayOutputStream::toByteArray);
    }
}
