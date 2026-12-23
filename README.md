# Mekano Serverless: login

[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Serverless&metric=alert_status)](https://sonarcloud.io/summary/overall?id=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Serverless) [![Cobertura](https://sonarcloud.io/api/project_badges/measure?project=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Serverless&metric=coverage)](https://sonarcloud.io/summary/overall?id=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Serverless)

Função AWS Lambda que emite o JWT Ed25519 de **cliente** (CPF), **equipe** (usuário e senha) e **serviço** (identificador e segredo), com limite de tentativas (RN-062 a RN-064). Os cinco serviços só validam o token.

**Dados:** não acessa o banco de nenhum serviço; consulta o Registry por API (ADR-025). O único estado próprio é o contador de tentativas em **DynamoDB** (chave-valor, com TTL e chaves em HMAC). Segredos ficam no Secrets Manager.

Stack: Java 17, Quarkus 3.40, API Gateway HTTP API, Maven, Terraform.

## Arquitetura do produto

```mermaid
flowchart LR
    U["Cliente e equipe"] -->|login| SLS["Serverless: login JWT"]
    SLS -->|REST interno| REG["Registry<br/>PostgreSQL"]
    U -->|REST com JWT| OS["OS<br/>PostgreSQL"]
    U -->|REST com JWT| BIL["Billing<br/>PostgreSQL"]
    U -->|REST com JWT| EXE["Execution<br/>DynamoDB"]
    U -->|REST com JWT| REG
    U -->|REST com JWT| SUP["Supplies<br/>PostgreSQL"]
    OS -->|"SNS os-events.fifo"| BIL
    OS -->|"SNS os-events.fifo"| EXE
    OS -->|"SNS os-events.fifo"| SUP
    BIL -->|"SQS os-inbound.fifo"| OS
    EXE -->|"SQS os-inbound.fifo"| OS
    SUP -->|"SQS os-inbound.fifo"| OS
    OS -->|REST| REG
    SUP -->|REST| REG
    BIL -->|REST| REG
    BIL -->|REST| OS
    EXE -->|REST| OS
    BIL <-->|"pagamento e webhook"| MP["Mercado Pago"]
    BIL -->|avisos| WA["Evolution API (WhatsApp)"]
    classDef atual fill:#ffd54f,stroke:#e65100,stroke-width:3px,color:#000
    class SLS atual
```

## Fluxo do login

```mermaid
flowchart LR
    C["Cliente, equipe ou serviço"] --> GW["API Gateway HTTP API"]
    GW --> L["Lambda Auth"]
    L -->|"bloqueio e tentativas"| D[("DynamoDB login_tentativas")]
    L -->|"rotas internas, token service:auth"| R["Registry (NLB interno)"]
    L -->|"chaves e segredos"| S["Secrets Manager"]
```

A função não publica nem consome eventos.

## Saga

A Saga do produto é coreografada entre os serviços de negócio (RN-049, ADR-010; justificativa no README de cada um). O login é uma operação síncrona de leitura, **não participa da Saga e não tem compensação**.

## Rotas

| Rota | Quem | Corpo |
|---|---|---|
| `POST /auth/token` | Cliente (RN-062, decidida) | `{"cpf": "529.982.247-25"}` |
| `POST /auth/token/equipe` *(proposta)* | Recepcionista, mecânico, almoxarife, administrador | `{"usuario": "...", "senha": "..."}` |
| `POST /auth/token/servico` *(proposta)* | Serviços do produto | `{"identificador": "execution", "segredo": "..."}` |

Resposta 200 (as três rotas): `{"access_token": "<jwt>", "token_type": "Bearer", "expires_in": 900}`.

| Status | Corpo | Quando |
|---|---|---|
| 400 | `{"error": "CPF_REQUIRED" \| "CPF_INVALID" \| "USUARIO_REQUIRED" \| "SENHA_REQUIRED" \| "IDENTIFICADOR_REQUIRED" \| "SEGREDO_REQUIRED" \| "INVALID_JSON", "request_id": "..."}` | Erro de formato. **Não conta como tentativa.** |
| 401 | `{"error": "AUTHENTICATION_FAILED", "request_id": "..."}` | Mesma resposta para CPF inexistente e cliente inativo; usuário inexistente, inativo e senha errada; identificador desconhecido e segredo errado. |
| 429 | `{"error": "TOO_MANY_ATTEMPTS", "retry_after_seconds": <n>, "request_id": "..."}` + `Retry-After` *(proposto, ERR-079)* | Bloqueio ativo. Vale mesmo com a credencial correta. |
| 500 | `{"error": "INTERNAL_ERROR", "request_id": "..."}` | Falha de configuração, Secrets Manager ou DynamoDB (falha fechada: nunca libera login sem o contador). |
| 503 | `{"error": "SERVICE_UNAVAILABLE", "request_id": "..."}` | Registry indisponível, lento ou com resposta inesperada (ADR-025). Login de cliente e de equipe; **não conta como tentativa**. |

Toda resposta traz `cache-control: no-store`. CPF, usuário, senha, segredo, token e chave nunca vão para log.

## JWT (SECURITY §1.1 e §1.2)

Cabeçalho: `alg=EdDSA`, `typ=JWT`, `kid=mekano-ed25519-01`. Mesma chave e mesmo emissor para os três tipos.

| Claim | Cliente | Equipe *(proposto)* | Serviço *(proposto)* |
|---|---|---|---|
| `iss`, `aud` | `mekano-api` | `mekano-api` | `mekano-api` |
| `sub` | UUID do cliente | UUID do usuário | `service:<nome>` |
| `name` | nome do cliente | nome do usuário | ausente |
| `groups` | `["cliente"]` | `["<perfil>"]` | `["service:<nome>"]` |
| `jti`, `iat`, `nbf`, `exp` | sim (900 s) | sim | sim |

Não existem os claims `clienteUuid`, `cpf` e `role`.

## Limite de tentativas (RN-064)

5 tentativas erradas para o mesmo CPF ou usuário, ou da mesma origem (IP informado pelo gateway), bloqueiam por 15 minutos. Contadores independentes; o login de serviço conta só pela origem. Conta o 401 (inclusive CPF ou usuário inexistentes); erro 400 não conta; login correto zera o contador do CPF ou usuário. Durante o bloqueio a função recusa sem consultar o Registry nem o Secrets Manager e **não renova** o bloqueio.

Tabela DynamoDB `<projeto>-<ambiente>-login_tentativas` (`CHAVE`, `TENTATIVAS`, `BLOQUEADO_ATE`, `ATUALIZADO_EM`, `TTL`). `CHAVE` é `CPF#<hmac>`, `USUARIO#<hmac>` ou `ORIGEM#<hmac>` (HMAC-SHA256 com segredo do Secrets Manager); nada em claro. O bloqueio gera o log `LOGIN_BLOCK_STARTED scope=<tipo>` (sem dado pessoal), contado pela métrica `Mekano/Auth LoginBloqueado`.

Parâmetros: `LOGIN_MAX_ATTEMPTS` (5) e `LOGIN_LOCK_MINUTES` (15).

## Consulta ao Registry (CR-011, ADR-025)

A função **não acessa o banco do Registry**. Ela assina para si um token `service:auth` (60 s, mesma chave e mesmo emissor) e chama:

| Rota | Corpo | Resposta usada |
|---|---|---|
| `POST <REGISTRY_API_URL>/internal/auth/clientes/consulta` | `{"cpf": "..."}` | 200 `{uuid, nome, ativo, perfil}`; 404 sem cadastro |
| `POST <REGISTRY_API_URL>/internal/auth/equipe/verificacao` | `{"usuario": "...", "senha": "..."}` | 200 `{uuid, nome, perfil}`; 401 credencial inválida |

O 404 e o 401 só valem como resposta de negócio com o cabeçalho `X-Mekano-Auth-Result` (`not-found`, `invalid-credentials`). Sem ele (token recusado, URL errada), e em qualquer outro status, erro de rede ou tempo esgotado, o login responde **503** e a tentativa não conta. A senha da equipe é conferida no Registry; o hash não sai dele. O identificador `auth` é reservado e não obtém token pela rota de serviço.

Tempos limite: `REGISTRY_CONNECT_TIMEOUT_MS` (2000) e `REGISTRY_TIMEOUT_MS` (5000).

## Segredos (Secrets Manager)

O Terraform cria só os contêineres (`infra/terraform/secrets.tf`); os **valores** são gravados fora do repositório e fora do state. Nenhum segredo passa pelo GitHub Secrets nem pela configuração da Lambda.

| Segredo | Conteúdo |
|---|---|
| `mekano/<env>/auth/jwt-private-key` | Chave privada Ed25519 (PEM PKCS8, texto ou Base64) |
| `mekano/<env>/auth/jwt-public-key` | Chave pública correspondente, lida pelos 5 serviços (RN-063-4) |
| `mekano/<env>/auth/login-hmac` | Segredo do HMAC das chaves de tentativas |
| `mekano/<env>/auth/servico/<nome>` | Segredo de cada serviço: `execution`, `registry`, `billing`, `os`, `supplies-purchase`, `estoque` |

O par de chaves JWT é gerado e gravado nos dois segredos por `scripts/generate-keys.ps1 -Environment <env>` (depois do primeiro apply). Os demais, pelo operador, nunca versionados:

```bash
aws secretsmanager put-secret-value --secret-id mekano/dev/auth/login-hmac --secret-string file://.keys/login-hmac.txt
```

Alternativa só para ambiente local (não usada no deploy): `JWT_PRIVATE_KEY_B64`.

## Configuração de runtime

Definida no Terraform (`main.tf`), somente valores não sensíveis: `REGISTRY_API_URL`, `JWT_PRIVATE_KEY_SECRET_ID`, `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_TTL_SECONDS`, `JWT_KEY_ID`, `SERVICE_NAMES`, `SERVICE_SECRET_PREFIX`, `LOGIN_ATTEMPTS_TABLE`, `LOGIN_MAX_ATTEMPTS`, `LOGIN_LOCK_MINUTES`, `LOGIN_HMAC_SECRET_ID`.

Variáveis do GitHub Actions: `AWS_REGION` e `REGISTRY_API_URL` (**obrigatória** no deploy, `http://<hostname>/api/v4`; variável Terraform `registry_api_url`).

### REGISTRY_API_URL e ordem de deploy

O Registry expõe para a função o NLB interno do Service `mekano-registry-internal`; o CD dele mostra o valor no resumo do workflow. Como o CD do Registry precisa da chave pública criada por este repositório, o primeiro ciclo é:

1. deploy deste repositório com um valor provisório (ex.: `http://registry.invalid/api/v4`; o login de serviço funciona, o de cliente e equipe responde 503);
2. gravar os segredos (`generate-keys.ps1`, HMAC e segredos de serviço);
3. CD do Registry;
4. atualizar `REGISTRY_API_URL` com o hostname mostrado e repetir o deploy.

A chamada é HTTP dentro da VPC (sem TLS): o NLB é interno e o token é obrigatório.

## Rede

A Lambda usa a VPC (tag `Name=mekano-vpc`, ADR-021/CR-009) e as subnets privadas (`kubernetes.io/role/internal-elb=1`). Em `network.tf` o Terraform cria os VPC endpoints que dão acesso privado, sem NAT e sem SSM: gateway do DynamoDB (nas route tables das subnets privadas) e interface do Secrets Manager (nas subnets privadas, com DNS privado e um security group que aceita 443 só da Lambda). Se a VPC já tiver um endpoint de Secrets Manager com DNS privado, o apply falha por conflito: reutilize o existente e remova o recurso.

## API e Postman

Não há Swagger: é uma Lambda, com as três rotas acima. Coleção Postman: [Mekano-Serverless](docs/postman/Mekano-Serverless.postman_collection.json) (preencha `authUrl` e as credenciais nas variáveis). Eventos de exemplo para invocar a função estão em [events](events).

## Executar localmente

Não há servidor local: a função roda na AWS Lambda. Localmente, o comportamento é verificado pelos testes (`mvn clean verify`), que simulam Registry, DynamoDB e Secrets Manager.

## Testes e cobertura

```bash
mvn clean verify
```

O build falha abaixo de **80%** de linhas. Relatório em `target/site/jacoco/index.html`; o artefato da Lambda é `target/function.zip`.

**Evidência medida com JaCoCo em 22/12/2026** (`verify` local com sucesso: 97 testes, 0 falhas, 0 erros, 0 ignorados):

| Escopo | Linhas | Instruções | Ramos |
|---|---|---|---|
| Função | **98,6%** (549/557) | 99,0% | 92,9% |

SonarCloud: [FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Serverless](https://sonarcloud.io/summary/overall?id=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Serverless). O plano Free só analisa a branch principal e os PRs voltados para ela, então os badges refletem essa branch e podem não incluir o que ainda está em PR.

## CI/CD e deploy

- **CI** ([deploy.yml](.github/workflows/deploy.yml)): PR e push em `develop` e `main` rodam build, testes e gate; PR roda `terraform fmt/validate`; SonarCloud analisa a `main` e os PRs para ela.
- **Deploy e destroy** são manuais (`workflow_dispatch`), no ambiente `dev`. O merge não implanta.
- Terraform em `infra/terraform`: Lambda, IAM, security group, logs e filtro de métrica, tabela DynamoDB, contêineres de segredo, API Gateway e os VPC endpoints do DynamoDB e do Secrets Manager. Não cria VPC nem banco relacional.
- Variáveis do GitHub Actions: `AWS_REGION` e `REGISTRY_API_URL` (`http://<hostname>/api/v4`). Ordem do primeiro ciclo: (1) deploy com URL provisória; (2) gravar os segredos (`scripts/generate-keys.ps1`); (3) CD do Registry; (4) atualizar `REGISTRY_API_URL` e repetir o deploy.

> **Estado do deploy:** os workflows, o Terraform e os manifestos existem no repositório, mas o deploy da fase 4 **ainda não foi executado nem validado na AWS** (22/12/2026). Em especial, falta confirmar na AWS que a Lambda alcança o NLB interno do Registry.

## Observabilidade

Logs no CloudWatch (sem CPF, usuário, senha, segredo ou token) e métrica `Mekano/Auth LoginBloqueado` a partir do log `LOGIN_BLOCK_STARTED`. A pilha do cluster ([Mekano-infrastructure-Observability](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-infrastructure-Observability)) cobre os cinco serviços, não a Lambda.

## Interpretações a confirmar

Cabeçalho `X-Mekano-Auth-Result` e corpo `SERVICE_UNAVAILABLE` no 503; rotas `/auth/token/equipe` e `/auth/token/servico`; campos `usuario`, `senha`, `identificador`, `segredo`; claims de equipe e serviço; `429` com `Retry-After` (alternativa: manter `401`); DynamoDB `login_tentativas` com HMAC; login de serviço limitado só por origem; `sub` do serviço = `service:<nome>`; nomes dos segredos.

## Repositórios do produto

- [OS (ordem de serviço, rede e cluster)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-OS-Service-API)
- [Billing (orçamento e pagamento)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Billing-Service-API)
- [Registry (cadastros)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Registry-Service-API)
- [Supplies (estoque e compras)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Supplies-Purchase-Request-Service-API)
- [Execution (fila e produção)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Execution-Service-API)
- [Observabilidade](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-infrastructure-Observability)
- [Documentação do produto](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-DOCS)
