package com.portabilidade.infrastructure.file;

import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.CSVParserBuilder;
import com.opencsv.exceptions.CsvValidationException;
import com.portabilidade.domain.exception.DataLoadingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Lê arquivos CSV de entrada em streaming.
 *
 * <p>Usa OpenCSV para RFC 4180 (aspas, separador e quebras de linha dentro de
 * campos). Detecta charset (UTF-8 x ISO-8859-1) por amostra e separador
 * (; ou ,) pelo header. Headers são normalizados (lowercase, sem acento,
 * espaços → underscore) e aliases exatos de telefone viram {@code telefone}.</p>
 */
public class CsvInputReader implements InputFileReader {

    private static final Logger log = LoggerFactory.getLogger(CsvInputReader.class);
    private static final Charset LATIN_1 = StandardCharsets.ISO_8859_1;
    private static final int CHARSET_SAMPLE_BYTES = 64 * 1024;
    private static final int HEADER_MARK_LIMIT = 1024 * 1024;

    private static final Set<String> PHONE_COLUMN_ALIASES = Set.of(
            "telefone", "fone", "celular", "numero", "tel", "phone", "mobile",
            "msisdn", "ddd_numero", "nr_telefone", "numero_telefone",
            "telefone_fixo", "telefone_celular", "fone_celular"
    );

    @Override
    public boolean supports(String filePath) {
        return filePath != null && filePath.toLowerCase(Locale.ROOT).endsWith(".csv");
    }

    @Override
    public List<Map<String, String>> read(String filePath) {
        List<Map<String, String>> rows = new ArrayList<>();
        try (CloseableRowIterator it = stream(filePath)) {
            while (it.hasNext()) {
                rows.add(it.next());
            }
        }
        log.info("CSV lido: {} linhas de '{}'", rows.size(), Path.of(filePath).getFileName());
        return rows;
    }

    @Override
    public CloseableRowIterator stream(String filePath) {
        Path path = Path.of(filePath);
        if (!Files.exists(path)) {
            throw new DataLoadingException("Arquivo não encontrado: " + filePath);
        }

        Charset charset = detectCharset(path);
        try {
            BufferedReader buffered = new BufferedReader(
                    new InputStreamReader(Files.newInputStream(path), charset), 64 * 1024);
            buffered.mark(HEADER_MARK_LIMIT);
            String firstLine = buffered.readLine();
            buffered.reset();
            if (firstLine == null) {
                buffered.close();
                return new EmptyRowIterator();
            }

            char separator = detectSeparator(firstLine);
            CSVReader csv = new CSVReaderBuilder(buffered)
                    .withCSVParser(new CSVParserBuilder()
                            .withSeparator(separator)
                            .withQuoteChar('"')
                            .withIgnoreLeadingWhiteSpace(true)
                            .build())
                    .build();

            String[] rawHeader = csv.readNext();
            if (rawHeader == null) {
                csv.close();
                return new EmptyRowIterator();
            }
            return new CsvIterator(csv, normalizeHeaders(rawHeader), path);
        } catch (IOException | CsvValidationException e) {
            throw new DataLoadingException("Não foi possível ler o CSV: " + filePath, e);
        }
    }

    /**
     * Amostra os primeiros 64 KiB e tenta decodificar como UTF-8 estrito.
     * Bytes malformados indicam ISO-8859-1; uma sequência multibyte cortada
     * no fim da amostra é apenas "underflow" e continua sendo UTF-8.
     */
    private Charset detectCharset(Path path) {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] sample = in.readNBytes(CHARSET_SAMPLE_BYTES);
            CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            CharBuffer chars = CharBuffer.allocate(sample.length + 1);
            CoderResult result = decoder.decode(ByteBuffer.wrap(sample), chars, false);
            return result.isMalformed() || result.isUnmappable()
                    ? LATIN_1
                    : StandardCharsets.UTF_8;
        } catch (IOException e) {
            throw new DataLoadingException("Falha ao detectar charset do CSV: " + path, e);
        }
    }

    /** Iterator streaming: mantém apenas a linha corrente em memória. */
    private static final class CsvIterator implements CloseableRowIterator {
        private final CSVReader csv;
        private final String[] headers;
        private final Path path;
        private Map<String, String> next;
        private boolean closed;

        CsvIterator(CSVReader csv, String[] headers, Path path) {
            this.csv = csv;
            this.headers = headers;
            this.path = path;
            advance();
        }

        private void advance() {
            next = null;
            try {
                String[] cols;
                while ((cols = csv.readNext()) != null) {
                    Map<String, String> row = new LinkedHashMap<>();
                    boolean allBlank = true;
                    for (int i = 0; i < headers.length; i++) {
                        String val = i < cols.length && cols[i] != null ? cols[i].trim() : "";
                        if (!val.isBlank()) {
                            allBlank = false;
                        }
                        row.put(headers[i], val);
                    }
                    if (!allBlank) {
                        next = row;
                        return;
                    }
                }
                close();
            } catch (IOException | CsvValidationException e) {
                close();
                throw new DataLoadingException("Erro ao fazer streaming do CSV: " + path, e);
            }
        }

        @Override
        public boolean hasNext() {
            return next != null;
        }

        @Override
        public Map<String, String> next() {
            if (next == null) {
                throw new NoSuchElementException();
            }
            Map<String, String> current = next;
            advance();
            return current;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                try {
                    csv.close();
                } catch (IOException e) {
                    log.debug("Falha ao fechar CSV {}: {}", path, e.getMessage());
                }
            }
        }
    }

    private static final class EmptyRowIterator implements CloseableRowIterator {
        @Override public boolean hasNext() { return false; }
        @Override public Map<String, String> next() { throw new NoSuchElementException(); }
        @Override public void close() { }
    }

    /**
     * Normaliza headers e mapeia aliases EXATOS de telefone. A versão anterior
     * usava {@code contains}, o que transformava "numero_pedido" em telefone.
     */
    private static String[] normalizeHeaders(String[] raw) {
        String[] result = new String[raw.length];
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < raw.length; i++) {
            String h = raw[i] == null ? "" : raw[i];
            h = h.replace("\uFEFF", "").trim().toLowerCase(Locale.ROOT)
                    .replaceAll("[\"']", "")
                    .replaceAll("\\s+", "_");
            h = Normalizer.normalize(h, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
            if (PHONE_COLUMN_ALIASES.contains(h)) {
                h = "telefone";
            }
            if (h.isEmpty()) {
                h = "col_" + i;
            }
            String unique = h;
            int suffix = 2;
            while (seen.contains(unique)) {
                unique = h + "_" + suffix++;
            }
            seen.add(unique);
            result[i] = unique;
        }
        return result;
    }

    /** Conta separadores fora de aspas para escolher ; ou , no header. */
    private static char detectSeparator(String headerLine) {
        long semicolons = 0;
        long commas = 0;
        boolean quoted = false;
        for (int i = 0; i < headerLine.length(); i++) {
            char c = headerLine.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (!quoted) {
                if (c == ';') semicolons++;
                else if (c == ',') commas++;
            }
        }
        return semicolons >= commas ? ';' : ',';
    }
}
