# Mekano-Serverless — Lambda Auth

Função de login do Mekano. Emite o JWT Ed25519 de **cliente** (CPF), de **equipe** (usuário e senha) e de **serviço** (identificador e segredo), com limite de tentativas.

Features atendidas: RN-062 (login do cliente por CPF), RN-063 (tokens de equipe e de serviço), RN-064 (limite de tentativas de login). Itens marcados *(proposto)* seguem a spec e aguardam confirmação (ver "Interpretações a confirmar").

## Stack

- Java 17
- Quarkus 3.40.1.1
- AWS Lambda (HTTP API gateway, payload 2.0)
- API interna do Registry por HTTP (`java.net.http`); sem acesso a banco
- DynamoDB (contador de tentativas) e Secrets Manager (segredos)
- JWT Ed25519 / EdDSA
- Maven + JaCoCo
- Terraform
- JUnit 5 + Mockito
- GitHub Actions + OIDC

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

## Arquitetura

```text
Cliente / Equipe / Serviço
   |
   | POST /auth/token | /auth/token/equipe | /auth/token/servico
   v
API Gateway HTTP API (infra/terraform/gateway.tf)
   |
   v
Lambda Auth (AuthLambda)
   |
   +--> LoginAttemptLimiter ----> DynamoDB  login_tentativas (HMAC das chaves)
   |         (consulta o bloqueio ANTES de chamar o Registry ou ler segredos)
   +--> Registry, rotas internas (token service:auth), via NLB interno da VPC
   +--> Secrets Manager: chave JWT, HMAC, segredos de serviço
   +--> JWT Ed25519
```

Camadas: `domain` (portas e registros), `application` (serviços de login e limitador), `infrastructure` (cliente HTTP do Registry, DynamoDB, Secrets Manager, JWT), `entrypoint` (handler da Lambda).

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

## Build e testes

```bash
mvn clean verify
```

`verify` roda os testes unitários e o gate do JaCoCo (**mínimo de 80% de linhas**, `coverage.minimum` no `pom.xml`; o build falha abaixo disso). Relatório em `target/site/jacoco/index.html`. O artefato da Lambda é `target/function.zip`.

Cobertura medida em 22/12/2026: **98,6% das linhas** (545 de 553); 97 testes.

## Terraform

O Serverless cria: Lambda, IAM runtime role e política mínima, Security Group, CloudWatch Log Group e filtro de métrica, tabela DynamoDB `login_tentativas`, contêineres do Secrets Manager e o HTTP API do login (rotas, integração, stage e permissão).

Não cria: VPC, RDS, VPC Peering. Os VPC endpoints do DynamoDB e do Secrets Manager são criados aqui (`network.tf`).

## CI/CD

PR e push executam `Build + Tests` (inclui o gate de cobertura) e `Terraform fmt/validate`. Deploy e destroy são manuais (`workflow_dispatch`) e restritos a `dev`. SonarCloud é a feature RN-053 (task RN-053-6) e não está neste CI.

## Smoke test

O workflow invoca a Lambda com CPF inválido e espera HTTP 400 (não depende de banco nem de segredos). Eventos de exemplo em `events/`.

## Interpretações a confirmar

Cabeçalho `X-Mekano-Auth-Result` e corpo `SERVICE_UNAVAILABLE` no 503; rotas `/auth/token/equipe` e `/auth/token/servico`; campos `usuario`, `senha`, `identificador`, `segredo`; claims de equipe e serviço; `429` com `Retry-After` (alternativa: manter `401`); DynamoDB `login_tentativas` com HMAC; login de serviço limitado só por origem; `sub` do serviço = `service:<nome>`; nomes dos segredos.
