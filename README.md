# Portabilidade Numérica Batch

Aplicação Java (Maven) para resolver a **operadora atual de um número de telefone**
brasileiro usando **portabilidade numérica oficial** (base DuckDB) com *fallback* por
prefixo (JSON) e dicionário de operadoras (CSV).

Dado um arquivo de entrada com telefones, o programa gera um arquivo de saída enriquecido
com a coluna `operadora` e a `fonte_consulta` (`portabilidade`, `prefixo`, `invalido`
ou `nao_identificado`).

---

## Índice

- [Pré-requisitos](#pré-requisitos)
- [Estrutura do projeto](#estrutura-do-projeto)
- [Como compilar](#como-compilar)
- [Como executar](#como-executar)
- [Executar com Docker](#executar-com-docker)
- [Formato dos arquivos de entrada](#formato-dos-arquivos-de-entrada)
- [Formato da saída](#formato-da-saída)
- [Como funciona a resolução](#como-funciona-a-resolução)
- [Taxa de acerto](#taxa-de-acerto)
- [Testes](#testes)
- [Configuração de caminhos](#configuração-de-caminhos)
- [Solução de problemas](#solução-de-problemas)

---

## Pré-requisitos

| Ferramenta | Versão | Verificação |
|------------|--------|-------------|
| JDK | 21+ (LTS, testado com Temurin 21) | `java -version` |
| Apache Maven | 3.9+ | `mvn -version` |
| Memória RAM | recomendado 4 GB+ | — |

> O projeto compila com `release` 21 (multi-módulo Maven). No Windows, se o Maven
> reclamar de `JAVA_HOME`, defina antes de rodar os comandos:
> ```powershell
> $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
> ```

---

## Estrutura do projeto

```
portabilidade-java/                       # Parent POM (multi-módulo, Java 21)
├── pom.xml                               # Build Maven (CI: JaCoCo + Checkstyle)
├── .github/workflows/ci.yml              # Pipeline de CI (build + testes + quality gate)
├── Operadoras.csv                        # Dicionário de EXEMPLO (3 operadoras)
├── Operadoras_completo.csv               # Dicionário COMPLETO (738 operadoras, 100% cobertura)
├── prefixos_operadora.json               # Mapa prefixo(7d) → operadora (fallback)
├── base_portabilidade/
│   └── portabilidade.duckdb              # Base oficial de portabilidade (~56 M registros)
├── entrada/                              # Coloque AQUI os .csv/.xlsx de entrada
├── saida/                                # O programa gera AQUI os FINAL_*.csv
├── logs/                                 # portabilidade.log
├── portability-core/                     # ← Domínio + Aplicação + Portas (hexágono central)
│   └── src/main/java/com/portabilidade/
│       ├── domain/    (modelos, exceções)
│       ├── application/  (casos de uso, portas/interfaces)
│       └── service/   (PhoneNormalizer, PortabilityResolutionService, ProcessResult)
├── portability-adapters/                 # ← Adaptadores de saída (infraestrutura)
│   └── src/main/java/com/portabilidade/infrastructure/
│       ├── file/        (leitores CSV/Excel, scanner)
│       ├── loader/      (carga de Operadoras.csv e prefixos JSON)
│       ├── output/      (CsvOutputWriter)
│       ├── repository/  (DuckDbPortabilityRepository)
│       └── resolver/    (JsonPrefixResolver)
├── portability-batch/                    # ← Camada de entrada (main + orquestração)
│   └── src/main/java/com/portabilidade/
│       ├── PortabilityApplication.java   # Ponto de entrada (main)
│       └── application/PortabilityBatchProcessor.java
└── portability-api/                      # ← API REST hexagonal (Spring Boot 3.3 / Java 21)
    └── src/main/java/com/portabilidade/
        ├── application/usecase/          # Casos de uso (ConsultPortability, SubmitBatch)
        └── infrastructure/
            ├── web/                      # Controllers, DTOs, RFC 7807, OpenAPI
            ├── repository/               # Adapter DuckDB + cache Caffeine
            └── batch/                    # Executor de jobs de batch (multipart CSV/XLSX)
```

---

## Como compilar

Abra o terminal na pasta do projeto e rode:

```powershell
cd d:\portabilidade-java
mvn clean package
```

Isso gera o **fat-jar** executável:

```
portability-batch/target/portabilidade-java.jar
```

> O jar já inclui todas as dependências (DuckDB, POI, OpenCSV, Jackson, Logback)
> graças ao `maven-assembly-plugin` (`jar-with-dependencies`) montado no módulo
> `portability-batch`.

O `mvn verify` também executa o **quality gate** do CI local: Checkstyle (estilo) e
JaCoCo (cobertura mínima configurada no parent POM). Os relatórios ficam em
`*/target/site/jacoco/`.

Para compilar **sem rodar os testes** (mais rápido):

```powershell
mvn -DskipTests package
```

---

## Como executar

### 1. Coloque os arquivos de entrada

Copie seus arquivos `.csv` ou `.xlsx` para a pasta `entrada/`. Exemplo de `entrada/contatos.csv`:

```csv
nome;telefone
Joao;11987654321
Maria;21912345678
Carlos;1133334444
```

### 2. Execute o jar

```powershell
java -jar portability-batch/target/portabilidade-java.jar
```

O programa vai:
1. Escanear `entrada/` em busca de `.csv`/`.xlsx`.
2. Para cada arquivo: ler → normalizar → consultar DuckDB → fallback prefixo → escrever saída.
3. Gerar `saida/FINAL_aaaammdd_HHmm_<nome>.csv`.

### 3. Exemplo de saída (`saida/FINAL_20260720_1430_contatos.csv`)

```csv
nome;telefone;operadora;fonte_consulta
Joao;11987654321;CLARO;portabilidade
Maria;21912345678;VIVO;portabilidade
Carlos;1133334444;CLARO;portabilidade
```

### Executar via Maven (sem gerar jar)

```powershell
mvn -q exec:java -Dexec.mainClass=com.portabilidade.PortabilityApplication
```
> Requer o plugin `exec` ou rodar a classe diretamente pela IDE.

---

## Executar com Docker

O projeto inclui `Dockerfile` (multi-stage) e `docker-compose.yml`. A imagem é
construída compilando o projeto Maven dentro do container e roda o fat-jar. A base
DuckDB (~1,6 GB) **não** é copiada para a imagem — ela é montada como volume para
não inflar a imagem e permitir atualização da base sem rebuild.

### Pré-requisitos Docker

- Docker Engine 20.10+ e Docker Compose v2 (`docker compose`).

### 1. Build da imagem

```powershell
# Via docker compose (recomendado)
docker compose build

# Ou via docker build direto
docker build -t portabilidade-java:latest .
```

### 2. Coloque os arquivos de entrada

```powershell
Copy-Item seus_arquivos/*.csv -Destination entrada/
# ou simplesmente solte os .csv/.xlsx na pasta entrada/
```

### 3. Execute com docker compose

```powershell
docker compose up
```

O container processa tudo em `entrada/`, grava os resultados em `saida/` e encerra.
Os volumes mapeiam:

| Host | Container | Uso |
|------|-----------|-----|
| `./base_portabilidade` | `/app/base_portabilidade` | Base DuckDB (read-only — ver nota abaixo) |
| `./entrada` | `/app/entrada` | Arquivos de entrada |
| `./saida` | `/app/saida` | Arquivos de saída (`FINAL_*.csv`) |
| `./logs` | `/app/logs` | Log da aplicação |
| `./Operadoras.csv` | `/app/Operadoras.csv` | Dicionário (read-only) |
| `./Operadoras_completo.csv` | `/app/Operadoras_completo.csv` | Dicionário completo (read-only) |
| `./prefixos_operadora.json` | `/app/prefixos_operadora.json` | Prefixos (read-only) |

> **Nota importante — base DuckDB:** a API/batch abrem a base em
> `access_mode=read_only`; por isso o volume pode ser montado como `:ro`. O
> `docker-compose.yml` já monta `./base_portabilidade` como somente-leitura.
> O índice deve existir no arquivo (criado no provisionamento).

### 4. Executar via docker run (sem compose)

```powershell
docker run --rm `
  -v ${PWD}/base_portabilidade:/app/base_portabilidade:ro `
  -v ${PWD}/entrada:/app/entrada `
  -v ${PWD}/saida:/app/saida `
  -v ${PWD}/logs:/app/logs `
  portabilidade-java:latest
```

### 5. Verificar a saída

```powershell
Get-ChildItem saida/
# Ex.: saida/FINAL_20260720_1704_contatos.csv
```

### Limpar o container/imagem

```powershell
docker compose down          # remove os containers
docker compose down -v       # remove também volumes anônimos
docker rmi portabilidade-java:latest portability-api:latest portability-bff:latest portability-ui:latest
```

### Stack completa (API + BFF + UI + RabbitMQ)

A Fase 0 adicionou imagens para todos os componentes. O compose sobe:

| Serviço | URL | Imagem |
|---------|-----|--------|
| UI Angular (nginx) | http://localhost:4200 | `Dockerfile-ui` |
| BFF WebFlux | http://localhost:8081 | `Dockerfile-bff` |
| API REST | http://localhost:8080 | `Dockerfile-api` |
| RabbitMQ (opcional) | http://localhost:15672 | imagem oficial |

```powershell
docker compose build
docker compose up -d portability-api portability-bff portability-ui rabbitmq
# UI: http://localhost:4200
# Para usar a fila durável: $env:FEATURE_BATCH_QUEUE="true"; docker compose up -d
```

O nginx da UI faz proxy same-origin de `/bff/` para o BFF, então o bundle de
produção usa `bffBaseUrl: '/bff/v1'` (sem host fixo e sem CORS no browser).

---

## Formato dos arquivos de entrada

- **Extensões suportadas:** `.csv` e `.xlsx` (primeira aba).
- **Codificação:** UTF-8 ou ISO-8859-1 (detectado automaticamente).
- **Separador CSV:** `;` ou `,` (detectado pela primeira linha).
- **Coluna obrigatória de telefone.** Qualquer um destes nomes é aceito (case-insensitive,
  acentos ignorados):
  `telefone`, `fone`, `celular`, `numero`, `número`, `tel`, `phone`, `mobile`,
  `msisdn`, `ddd_numero`, `nr_telefone`, `numero_telefone`, `telefone_fixo`,
  `telefone_celular`, `fone_celular` (aliases comparados por igualdade estrita).

Formatos de número aceitos (serão normalizados):

| Entrada bruta | Normalizado | Tipo |
|---------------|-------------|------|
| `(11) 98765-4321` | `11987654321` | Celular 11d |
| `11987654321` | `11987654321` | Celular 11d |
| `+55 11 98765-4321` | `11987654321` | Celular 11d |
| `1133334444` | `1133334444` | Fixo 10d (mantido!) |
| `551133334444` | `1133334444` | Fixo 10d |
| `0800 123 4567` | `08001234567` | Serviço 0800 (preservado) |

> **Importante:** números fixos de 10 dígitos **não** recebem o "9" — a base armazena
> fixos e celulares em formatos diferentes, e inserir o "9" quebraria a busca.
> Números `0800` são mantidos como `String` e resolvidos pela tabela de prefixos
> (não passam por `Long`, que perderia o zero à esquerda).
>
> O fallback legado 11→10 dígitos (celular antigo sem o nono dígito) é opcional:
> `LEGACY_MOBILE_FALLBACK=false` desliga a heurística e evita casar um celular
> com um fixo real de mesmo sufixo. O padrão é `true` para compatibilidade.

---

## Formato da saída

- Arquivo: `saida/FINAL_aaaammdd_HHmm_<nomeOriginal>.csv`
- Encoding: **UTF-8 com BOM** (abre correto no Excel).
- Separador: `;`
- Colunas: todas as originais **+** `operadora` **+** `fonte_consulta`.

Valores de `fonte_consulta`:
- `portabilidade` — achado na base oficial DuckDB (mais confiável).
- `prefixo` — achado pelo mapa de prefixos JSON (fallback, menos preciso).
- `invalido` — número não normalizável (ex.: muito curto).
- `nao_identificado` — não encontrado em nenhuma fonte.

---

## Como funciona a resolução

```mermaid
flowchart TD
    A[Arquivo de entrada] --> B[Normalizar número]
    B --> C{Válido?}
    C -- não --> D[fonte=invalido]
    C -- sim --> E[Consulta DuckDB portabilidade]
    E --> F{Achou RN1?}
    F -- sim --> G[operadora = dict RN1]
    F -- não --> H[Fallback prefixo JSON 11d]
    H --> I{Achou?}
    I -- sim --> J[operadora=prefixo]
    I -- não --> K[Fallback prefixo fixo 10d]
    K --> L{Achou?}
    L -- sim --> J
    L -- não --> M[nao_identificado]
```

**Ordem de prioridade:** DuckDB (oficial) → prefixo JSON (11d celular) → prefixo JSON
(10d fixo) → não identificado.

---

## Taxa de acerto

A base tem **55,9 milhões** de registros (438 RN1 distintos). Com o dicionário
**completo** (`Operadoras_completo.csv`, 738 operadoras), a simulação em amostra de
300 mil números atingiu **100% de identificação** e acerto.

Principais melhorias já aplicadas (ver `README_MELHORIAS.md`):
1. `PhoneNormalizer` não insere "9" em fixos (corrigia 0,4% → 100% em fixos).
2. Dicionário de operadoras completo (3 → 738 operadoras).
3. `JsonPrefixResolver` suporta 10 e 11 dígitos.
4. Índice na tabela DuckDB + fallback 10d→11d.

---

## Testes

```powershell
mvn test
```

Executa a suíte JUnit 5 de todos os módulos Maven. A contagem varia com a evolução
do projeto (estado atual: **128 testes**: core 47, adapters 17, batch 6, API 40 e BFF 18), cobrindo
normalização, resolução por DuckDB, fallback de prefixo, números inválidos,
preservação de fixos, CSV RFC 4180, segurança, rate limit, mascaramento LGPD,
TTL de jobs, concorrência read-only, streaming do batch e contratos API/BFF.

Para o build completo com cobertura e smoke de contexto:

```powershell
mvn clean verify
```

> A suíte inclui testes `@SpringBootTest` que sobem o contexto da API com a fila
> ligada e desligada, impedindo a regressão do conflito de beans `BatchExecutor`.

---

## Configuração de caminhos

Todos os caminhos são resolvidos a partir do diretório onde o jar roda
(`AppPaths.java`):

| Recurso | Caminho relativo |
|---------|------------------|
| Entrada | `entrada/` |
| Saída | `saida/` |
| Base DuckDB | `base_portabilidade/portabilidade.duckdb` |
| Operadoras (exemplo) | `Operadoras.csv` |
| Operadoras (completo) | `Operadoras_completo.csv` (prioridade) |
| Prefixos | `prefixos_operadora.json` |
| Log | `logs/portabilidade.log` |

Para usar um dicionário de operadoras externo, basta colocar um
`Operadoras_completo.csv` (colunas `Nome da Prestadora;RN1`) na pasta do projeto.

---

## API REST (Fase 2 — Spring Boot 3.3 / Java 21)

O módulo `portability-api` expõe a mesma lógica de negócio do batch como serviço HTTP,
com arquitetura hexagonal (use cases no centro, adapters de web/persistência nas bordas).

### Executar

```bash
mvn -pl portability-api -am package
java -jar portability-api/target/portability-api-1.0.0-boot.jar
# porta padrão: 8080 | Swagger UI: http://localhost:8080/swagger-ui.html
```

### Endpoints

| Método | Rota | Descrição |
|--------|------|-----------|
| `POST` | `/api/v1/portabilidade/consultar` | Consulta 1..N números (sync, máx. 100 por request, deduplicados, cache Caffeine) |
| `POST` | `/api/v1/portabilidade/batch` | Upload multipart CSV/XLSX → retorna job ID (`202 Accepted`) |
| `GET` | `/api/v1/portabilidade/batch/{id}` | Status/progresso do job |
| `GET` | `/api/v1/portabilidade/batch/{id}/resultado` | Download do CSV de resultado |
| `DELETE` | `/api/v1/portabilidade/batch/{id}` | Remove job terminal e seu CSV |

Exemplo:

```bash
curl -s localhost:8080/api/v1/portabilidade/consultar \
  -H 'Content-Type: application/json' \
  -d '{"numeros":["11987654321","2125551234"]}'
```

Erros seguem **RFC 7807 ProblemDetails** (`application/problem+json`) e o contrato
OpenAPI 3 está em `/v3/api-docs`. Requisições são atendidas em **virtual threads**
(Java 21) com compressão gzip habilitada.

---

## Segurança e operação

A segurança é **opt-in**: o padrão de desenvolvimento sobe aberto, e produção deve
ligar as chaves abaixo.

| Variável | Onde | Efeito |
|---|---|---|
| `API_KEY` | API | Exige `X-API-Key` em `/api/**`. Vazio = desativado. |
| `BFF_API_KEY` | BFF | Chave enviada pelo BFF à API (mesmo valor de `API_KEY`). |
| `BFF_SECURITY_MODE` | BFF | `permit-all` (dev) ou `jwt` (OAuth2 resource server). |
| `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI` | BFF | Issuer do IdP quando `BFF_SECURITY_MODE=jwt`. |
| `BFF_RATE_LIMIT_PER_MINUTE` | BFF | Limite por IP (janela de 1 min); `0` desativa. |
| `RATE_LIMIT_ENABLED` | API | Rate limit por IP na API (Bucket4j, padrão `true`). |
| `RATE_LIMIT_CAPACITY` | API | Burst máximo por IP (padrão 60). |
| `RATE_LIMIT_REFILL` | API | Reposição de tokens por segundo (padrão 10). |
| `LGPD_AUDIT_LOG` | API | Registra amostra mascarada de números por lote na auditoria (padrão `true`). |
| `BATCH_TTL_MINUTES` | API | Retenção de jobs/CSVs terminais (padrão 1440). |
| `BATCH_CLEANUP_INTERVAL_MS` | API | Intervalo da limpeza periódica (padrão 10 min). |
| `LEGACY_MOBILE_FALLBACK` | API | `false` desliga o fallback 11→10 dígitos. |
| `DUCKDB_POOL_SIZE` | API | Conexões read-only reutilizáveis; `0` = nº de CPUs (máx. 8). |
| `BASE_METADATA_PATH` | API | Sidecar de metadados (default: `<duckdb>.metadata.json`). |
| `HEALTH_DUCKDB_REQUIRED` | API | `true` = readiness DOWN se a base DuckDB sumir. |
| `FEATURE_BATCH_QUEUE` | API | `true` = fila RabbitMQ; `false` = executor local. |

**Cabeçalhos de segurança:** API e BFF enviam `X-Content-Type-Options`,
`X-Frame-Options`, `Referrer-Policy` e `Permissions-Policy`; o nginx da UI repete
os headers. O BFF limita JSON/upload e devolve `429` com `Retry-After` quando o
rate limit é excedido. A API também limita requisições por IP com Bucket4j
(`429` RFC 7807, `Retry-After`, `X-RateLimit-Limit`/`X-RateLimit-Remaining`),
isentando `/actuator`, Swagger UI e `/v3/api-docs`.

**LGPD e logs:** respostas públicas usam `PhoneMasker.mask` (DDD + últimos 4
dígitos); logs de auditoria usam `PhoneMasker.maskForLog` (primeiros 4 + últimos
2 dígitos, amostra de até 5 números por lote).

**Correlation ID:** o cliente pode enviar `X-Correlation-Id` (formato seguro); a API
gera um UUID quando ausente, devolve no header e inclui no MDC/log de acesso. Os
logs registram método, path, status e duração — **sem query string e sem corpo**,
para não vazar telefone (LGPD).

---

## Kubernetes (Fase 2)

A decisão da Fase 2 foi **manter a base DuckDB em arquivo local**. Isso significa:

- A API roda com **1 réplica** e estratégia `Recreate`, usando o PVC
  `portability-data` (`ReadWriteOnce`).
- BFF e UI podem escalar horizontalmente (HPA incluído).
- O pool de conexões read-only (`DUCKDB_POOL_SIZE`) melhora a concorrência
  **dentro** de um pod; não habilita múltiplos pods sobre o mesmo arquivo.
- Para escalar a API no futuro, troque por snapshot read-only por pod ou Postgres
  (Fase 2.1 do plano).

Manifests em `k8s/`:

| Arquivo | Conteúdo |
|---|---|
| `namespace.yaml` | Namespace `portabilidade` |
| `configmap.yaml` | Feature flags, rate limit, fallback e pool |
| `api-deployment.yaml` | PVC, Deployment (1 réplica), Service e probes |
| `bff-deployment.yaml` | Deployment, Service e HPA |
| `ui-deployment.yaml` | Deployment, Service e HPA |
| `ingress.yaml` | Ingress nginx para a UI |
| `networkpolicy.yaml` | Default-deny + fluxos UI→BFF→API→Rabbit |
| `examples/` | Secret e pod temporário para carregar a base |

```powershell
# 1. Crie o Secret (opcional em dev; obrigatório para API key/JWT)
kubectl -n portabilidade create secret generic portability-secrets `
  --from-literal=api-key='troque-esta-chave' `
  --from-literal=bff-jwt-issuer-uri='https://idp.example/realms/portabilidade'

# 2. Aplique os manifests
kubectl apply -k k8s

# 3. Carregue a base no PVC (o pod da API fica em init até o arquivo existir)
kubectl -n portabilidade apply -f k8s/examples/base-loader.yaml
kubectl -n portabilidade exec base-loader -- mkdir -p /data/base_portabilidade /data/saida /data/uploads /data/logs
kubectl -n portabilidade cp ./base_portabilidade/portabilidade.duckdb portabilidade/base-loader:/data/base_portabilidade/portabilidade.duckdb
kubectl -n portabilidade exec base-loader -- chown -R 10001:10001 /data
kubectl -n portabilidade delete pod base-loader

# 4. Acompanhe o rollout
kubectl -n portabilidade rollout status deploy/portability-api
kubectl -n portabilidade get pods,hpa,ingress
```

> A base é lida em `access_mode=read_only`; o índice deve existir no arquivo
> (criado no provisionamento). O `initContainer` falha de forma explícita se a
> base não estiver no PVC, em vez de subir um pod vazio.

### Versionamento da base

Gere o sidecar ao publicar uma nova base (o arquivo fica ao lado do `.duckdb`):

```powershell
.\scripts\base-metadata.ps1 `
  -DuckDbPath .\base_portabilidade\portabilidade.duckdb `
  -Version 2026-11-01 `
  -DataAns 2026-11-01 `
  -Source ans
```

O sidecar contém `version`, `dataAns`, `checksumSha256`, `updatedAt`, `source` e
`recordCount`. A API lê o arquivo (ou `BASE_METADATA_PATH`) e expõe em
`/actuator/info`:

```json
{
  "base": {
    "version": "2026-11-01",
    "dataAns": "2026-11-01",
    "checksumSha256": "...",
    "updatedAt": "2026-11-03T12:00:00Z",
    "source": "ans",
    "recordCount": 55900000
  }
}
```

**Rollback:** mantenha a base anterior + sidecar; pare a API, troque os dois
arquivos no PVC, suba novamente e confirme o `version`/`checksumSha256` em
`/actuator/info`. O checksum é informativo; para verificá-lo manualmente use
`Get-FileHash -Algorithm SHA256`.

---

## Solução de problemas

| Sintoma | Causa provável | Solução |
|---------|----------------|---------|
| `Nenhum arquivo encontrado em 'entrada'` | Pasta vazia ou fora do diretório do jar | Coloque `.csv`/`.xlsx` em `entrada/` |
| Muitos `nao_identificado` | `Operadoras_completo.csv` ausente | Adicione o CSV completo de operadoras |
| `Erro ao consultar DuckDB` | Caminho/base incorreto ou arquivo travado | Confira `base_portabilidade/portabilidade.duckdb` |
| `Falha ao consultar DuckDB` só no Docker | Base ausente ou permissão do volume | Confira `./base_portabilidade/portabilidade.duckdb`; a base é aberta em `access_mode=read_only` e pode ser montada como `:ro` |
| Números fixos errados | Usando versão antiga do `PhoneNormalizer` | Recompile com `mvn clean package` |
| `JAVA_HOME` não definido | Maven não acha o JDK | `$env:JAVA_HOME = "C:\Program Files\Java\jdk-24"` |

---

## Licença

Uso interno.
