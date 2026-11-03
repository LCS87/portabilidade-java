package com.portabilidade.infrastructure.file;

import java.util.Iterator;
import java.util.Map;

/**
 * Iterator de linhas que também libera o arquivo/fonte subjacente.
 *
 * <p>Permite uso em try-with-resources, garantindo que leitores de CSV/XLSX
 * sejam fechados mesmo quando o processamento é interrompido no meio.</p>
 */
public interface CloseableRowIterator extends Iterator<Map<String, String>>, AutoCloseable {

    @Override
    void close();
}
