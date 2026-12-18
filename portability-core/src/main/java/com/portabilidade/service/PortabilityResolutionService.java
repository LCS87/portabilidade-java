package com.portabilidade.service;

import com.portabilidade.service.resolver.PortabilityRepository;
import com.portabilidade.service.resolver.PrefixResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Serviço principal de resolução de operadora por portabilidade numérica.
 *
 * Estratégia em duas etapas:
 *  1. Consulta DuckDB (portabilidade oficial)
 *  2. Fallback por prefixo JSON
 *
 * Depende apenas das interfaces (ports) PortabilityRepository e PrefixResolver — DIP aplicado.
 */
public class PortabilityResolutionService {

    private static final Logger log = LoggerFactory.getLogger(PortabilityResolutionService.class);

    private final PortabilityRepository repository;
    private final PrefixResolver prefixResolver;
    private final PhoneNormalizer normalizer;
    /** RN1 → nome da operadora, carregado do Operadoras.csv */
    private final Map<String, String> operatorsDict;

    /** Amostra máxima de números mascarados registrada por lote na auditoria LGPD. */
    private static final int AUDIT_SAMPLE = 5;
    /** Flag de registro de acesso (auditoria LGPD) — habilitada via app.lgpd.audit-log. */
    private boolean auditLog = true;

    public PortabilityResolutionService(PortabilityRepository repository,
                                        PrefixResolver prefixResolver,
                                        PhoneNormalizer normalizer,
                                        Map<String, String> operatorsDict) {
        this.repository = repository;
        this.prefixResolver = prefixResolver;
        this.normalizer = normalizer;
        this.operatorsDict = operatorsDict;
    }

    /**
     * Processa uma lista de números brutos e retorna o mapeamento original → operadora.
     *
     * @param rawNumbers lista de números como vieram no arquivo de entrada
     * @return ProcessResult com listas paralelas por posição (raw, operador, fonte)
     */
    public ProcessResult processNumbers(List<String> rawNumbers) {
        log.info("Processando {} números...", rawNumbers.size());

        // 1. Normalizar POR POSIÇÃO (mapa por texto bruto colidia quando o mesmo
        //    telefone aparecia formatado de formas diferentes ou duplicado).
        //    cleanPerLine preserva 0800; normalizedPerLine (Long) só tem
        //    assinantes consultáveis na base BIGINT.
        List<String> cleanPerLine = new ArrayList<>(rawNumbers.size());
        for (String raw : rawNumbers) {
            cleanPerLine.add(normalizer.getCleanDigits(raw));
        }
        List<Long> normalizedPerLine = new ArrayList<>(rawNumbers.size());
        for (String clean : cleanPerLine) {
            normalizedPerLine.add(normalizer.normalize(clean));
        }

        // 2. Coletar números válidos para consulta em lote
        List<Long> validNumbers = normalizedPerLine.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        // 3. Consultar DuckDB → mapa telefone → rn1
        Map<Long, String> rn1Map = Collections.emptyMap();
        if (!validNumbers.isEmpty()) {
            try {
                rn1Map = repository.findOperatorsByPhoneNumbers(validNumbers);
                log.info("DuckDB retornou {} correspondências de portabilidade", rn1Map.size());
            } catch (Exception e) {
                log.error("Falha ao consultar DuckDB — continuando apenas com prefixo: {}", e.getMessage());
            }
        }

        // 4. Resolver rn1 → nome usando dicionário de operadoras
        Map<Long, String> phoneToName = new HashMap<>();
        for (Map.Entry<Long, String> entry : rn1Map.entrySet()) {
            String rn1 = entry.getValue();
            String nome = operatorsDict.getOrDefault(rn1, rn1); // usa rn1 como fallback se não mapeado
            phoneToName.put(entry.getKey(), nome);
        }

        // 5. Montar resultado POR POSIÇÃO (indexado por linha, não pelo texto bruto —
        //    elimina colisões quando o mesmo telefone aparece formatado de formas diferentes)
        List<String> operators = new ArrayList<>(rawNumbers.size());
        List<String> sources   = new ArrayList<>(rawNumbers.size());

        for (int idx = 0; idx < rawNumbers.size(); idx++) {
            String cleanDigits = cleanPerLine.get(idx);
            boolean serviceNumber = normalizer.isServiceNumber(cleanDigits);
            Long normalized = normalizedPerLine.get(idx);

            // Inválido = não é assinante nem 0800; 0800 segue para o fallback
            // de prefixo sem perder o zero à esquerda.
            if (normalized == null && !serviceNumber) {
                operators.add(ProcessResult.NOT_IDENTIFIED);
                sources.add("invalido");
                continue;
            }

            if (normalized != null) {
                String byPortability = phoneToName.get(normalized);
                if (byPortability != null) {
                    operators.add(byPortability);
                    sources.add("portabilidade");
                    continue;
                }
            }

            // Fallback por prefixo (JsonPrefixResolver já tenta 7/6/5 dígitos nas
            // formas 10d e 11d internamente)
            String byPrefix = cleanDigits != null ? prefixResolver.resolve(cleanDigits) : null;
            if (byPrefix != null) {
                operators.add(byPrefix);
                sources.add("prefixo");
                continue;
            }

            operators.add(ProcessResult.NOT_IDENTIFIED);
            sources.add(ProcessResult.NOT_IDENTIFIED);
        }

        long portCount = sources.stream().filter("portabilidade"::equals).count();
        long prefixCount = sources.stream().filter("prefixo"::equals).count();
        long notFound = sources.stream().filter(ProcessResult.NOT_IDENTIFIED::equals).count();
        long invalid = sources.stream().filter("invalido"::equals).count();

        log.info("Resultado: portabilidade={}, prefixo={}, nao_identificado={}, invalido={}",
                portCount, prefixCount, notFound, invalid);

        // Fase 4 / LGPD: registro de acesso (auditoria) apenas com dados minimizados —
        // contagem + números mascarados (nunca o telefone por extenso).
        if (auditLog && !rawNumbers.isEmpty()) {
            List<String> masked = new ArrayList<>(Math.min(rawNumbers.size(), AUDIT_SAMPLE));
            for (int i = 0; i < Math.min(rawNumbers.size(), AUDIT_SAMPLE); i++) {
                masked.add(PhoneMasker.maskForLog(rawNumbers.get(i)));
            }
            log.info("AUDITORIA acesso: {} numeros (amostra mascarada: {})", rawNumbers.size(), masked);
        }

        return new ProcessResult(rawNumbers, operators, sources);
    }

    /** Habilita/desabilita o registro de acesso mascarado (auditoria LGPD). */
    public void setAuditLog(boolean auditLog) {
        this.auditLog = auditLog;
    }

    /**
     * Libera recursos do repositório (conexão DuckDB única por execução — Fase 1).
     * Idempotente; chamado pelo orquestrador ao fim do batch.
     */
    public void close() {
        repository.close();
    }
}
