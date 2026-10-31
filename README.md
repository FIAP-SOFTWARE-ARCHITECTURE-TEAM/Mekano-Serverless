# Mekano-Serverless — Lambda Auth

Serviço serverless responsável por autenticar clientes do Mekano por CPF e emitir JWT Ed25519.

## Stack

- Java 17
- Quarkus 3.40.1.1
- AWS Lambda
- PostgreSQL JDBC
- JWT Ed25519 / EdDSA
- Maven
- Terraform
- JUnit 5 + Mockito
- GitHub Actions + OIDC

## Responsabilidade

A Lambda executa:

1. validação matemática do CPF;
2. consulta do cliente no PostgreSQL;
3. validação de cliente ativo;
4. geração de access token JWT;
5. assinatura Ed25519 (`alg=EdDSA`).

## Arquitetura

```text
Cliente
   |
   | POST /auth/token
   v
API Gateway HTTP API
(Mekano-Infrastructure-K8s)
   |
   v
Lambda Auth
(Mekano-Serverless)
   |
   +--> CPF Validator
   |
   +--> PostgreSQL / RDS
   |      |
   |      +--> auth_customer_view
   |
   +--> JWT Ed25519
   v
200 access_token

VPC compartilhada 10.20.0.0/16
├── EKS
├── Lambda Auth
└── RDS
```

O API Gateway não pertence a este repositório. Ele é criado pelo `Mekano-Infrastructure-K8s`.

O Serverless também não cria VPC, RDS, Secrets Manager ou VPC Peering.

## Endpoint

```http
POST /auth/token
Content-Type: application/json

{
  "cpf": "529.982.247-25"
}
```

Resposta:

```json
{
  "access_token": "eyJhbGciOiJFZERTQSIs...",
  "token_type": "Bearer",
  "expires_in": 900
}
```

## JWT

Claims principais:

```json
{
  "iss": "mekano-api",
  "aud": "mekano-api",
  "sub": "UUID-CLIENTE",
  "name": "Cliente",
  "groups": ["cliente"],
  "iat": 0,
  "nbf": 0,
  "exp": 0,
  "jti": "UUID"
}
```

Header:

```json
{
  "alg": "EdDSA",
  "typ": "JWT",
  "kid": "mekano-ed25519-01"
}
```

## Banco de dados

A Lambda consulta a view:

```text
auth_customer_view
```

Contrato:

```text
customer_id   UUID
cpf           VARCHAR(11)
display_name  VARCHAR
status        VARCHAR
roles         TEXT[]
```

O SQL de referência está em:

```text
sql/auth_customer_view.example.sql
```

A view deve ser criada por migration no `Mekano-API`.

## Configuração de runtime

O workflow injeta as variáveis diretamente na configuração da Lambda:

```text
DB_HOST
DB_PORT
DB_NAME
DB_USERNAME
DB_PASSWORD
JWT_PRIVATE_KEY_B64
JWT_ISSUER
JWT_AUDIENCE
JWT_TTL_SECONDS
JWT_KEY_ID
ACTIVE_STATUSES
```

Secrets usados no GitHub Actions:

```text
DB_USERNAME
DB_PASSWORD
JWT_PRIVATE_KEY
```

Variáveis recomendadas:

```text
AWS_ROLE_ARN
AWS_REGION=us-east-1
TF_STATE_BUCKET
DB_NAME=mekano
JWT_ISSUER=mekano-api
JWT_AUDIENCE=mekano-api
```

## Rede

O Terraform descobre a VPC por:

```text
Project=mekano
Environment=dev|prod
```

A Lambda usa as private subnets marcadas com:

```text
kubernetes.io/role/internal-elb=1
```

O RDS `mekano-<env>` deve estar na mesma VPC.

## Build e testes

```bash
mvn clean verify
```

O artefato da Lambda é:

```text
target/function.zip
```

## Terraform

O Serverless cria somente:

- Lambda;
- IAM runtime role;
- Security Group da Lambda;
- CloudWatch Log Group.

Não cria:

- API Gateway;
- Secrets Manager;
- VPC;
- RDS;
- VPC Peering.

## CI/CD

PR para `develop` ou `main` executa:

```text
Build + Tests
Terraform fmt
Terraform validate
```

Deploy automático ocorre somente em push para `main`.

Para DEV, o deploy pode ser executado manualmente em `develop` via `workflow_dispatch`.

Mapeamento:

```text
develop -> dev
main    -> prod
```

Destroy é somente manual e exige:

```text
action=destroy
confirm=destroy
```

## Smoke test

O workflow executa um smoke test direto na Lambda com CPF inválido e espera HTTP 400.

Esse smoke test valida inicialização e handler, mas não valida a consulta real ao PostgreSQL. Para validar integração completa é necessário testar um CPF válido existente depois que `auth_customer_view` estiver disponível no banco.

## Segurança

Cliente inexistente e cliente inativo retornam a mesma resposta `401 AUTHENTICATION_FAILED`, reduzindo enumeração de CPFs.

CPF, senha, JWT e chave privada não devem ser registrados em logs.

## Dependências de infraestrutura

A ordem recomendada é:

```text
1. Mekano-Infrastructure-K8s
   -> VPC/EKS/Gateway

2. Mekano-Infrastructure-Database
   -> RDS na mesma VPC

3. Mekano-API
   -> migration auth_customer_view

4. Mekano-Serverless
   -> Lambda Auth
```
