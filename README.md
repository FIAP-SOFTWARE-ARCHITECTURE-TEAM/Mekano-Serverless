<<<<<<< HEAD
# Mekano-Serverless
Repositório  para uso exclusivo do serviço serverless de validação de CPF
=======
# Mekano-Serverless — Java + Quarkus

AWS Lambda para autenticação de cliente do Mekano.

## Stack

- Java 17 (AWS Lambda `java17.al2023`)
- Quarkus 3.40.1 LTS
- `quarkus-amazon-lambda`
- PostgreSQL JDBC
- AWS Secrets Manager
- JWT Ed25519 / EdDSA
- Maven
- Terraform
- JUnit 5 + Mockito

## Responsabilidade

A Function executa:

1. validação matemática do CPF;
2. consulta do cliente no PostgreSQL;
3. validação do status do cliente;
4. geração de access token JWT;
5. assinatura Ed25519 (`alg=EdDSA`).

## Arquitetura

```text
Cliente
   |
   | POST /auth/token
   v
API Gateway HTTP API
   |
   v
AWS Lambda
Java + Quarkus
   |
   +--> CPF Validator
   |
   +--> Secrets Manager
   |      |
   |      +--> DB secret
   |      +--> Ed25519 private key
   |
   +--> PostgreSQL / RDS Proxy
   |      |
   |      +--> auth_customer_view
   |
   +--> JWT EdDSA
   v
200 access_token

Cliente
   |
   | Authorization: Bearer <JWT>
   v
Mekano-API / Quarkus / EKS
   |
   +--> valida com a chave pública Ed25519
```

## Estrutura

```text
src/main/java/com/fiap/mekano/serverless/auth/
├── application/
│   ├── AuthenticationService.java
│   └── CpfValidator.java
├── domain/
│   ├── AuthenticationResult.java
│   ├── Customer.java
│   ├── exception/
│   └── port/
├── infrastructure/
│   ├── database/
│   ├── jwt/
│   └── secrets/
└── entrypoint/
    ├── AuthLambda.java
    └── AuthRequest.java
```

A estrutura segue Ports & Adapters:

```text
entrypoint
     |
     v
application
     |
     v
domain ports
  /       \
 v         v
database  jwt/secrets
```

## Endpoint

### Request

```http
POST /auth/token
Content-Type: application/json

{
  "cpf": "529.982.247-25"
}
```

### Resposta

```json
{
  "access_token": "eyJhbGciOiJFZERTQSIs...",
  "token_type": "Bearer",
  "expires_in": 900
}
```

## JWT

Exemplo de claims:

```json
{
  "iss": "mekano-auth",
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

A assinatura é produzida usando a implementação `Ed25519` do próprio JDK.

## Segurança

Cliente inexistente e cliente inativo retornam a mesma resposta:

```http
HTTP/1.1 401 Unauthorized
```

```json
{
  "error": "AUTHENTICATION_FAILED"
}
```

Isso reduz enumeração de CPFs cadastrados.

O CPF não é inserido no JWT e CPF/token/chave privada não são registrados nos logs.

> O fluxo CPF → JWT atende ao requisito do projeto. Em produção, CPF sozinho
> não deve ser tratado como prova forte de identidade; adicione OTP, senha,
> passkey ou outro fator.

## Banco de dados

A Function não depende diretamente das tabelas internas do Mekano-API.

Ela utiliza:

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

Adapte:

```text
sql/auth_customer_view.example.sql
```

ao schema real do Mekano.

## Secrets Manager

### Banco

`DB_SECRET_ARN`:

```json
{
  "host": "mekano-db.xxxxx.us-east-1.rds.amazonaws.com",
  "port": 5432,
  "dbname": "mekano",
  "username": "mekano",
  "password": "..."
}
```

Também é aceito `database` no lugar de `dbname`.

### Chave privada

`JWT_PRIVATE_KEY_SECRET_ARN` pode conter o PEM diretamente:

```text
-----BEGIN PRIVATE KEY-----
...
-----END PRIVATE KEY-----
```

ou:

```json
{
  "private_key": "-----BEGIN PRIVATE KEY-----\n...\n-----END PRIVATE KEY-----"
}
```

A chave privada fica somente na Function.

O Mekano-API recebe a chave pública.

## Gerar Ed25519

PowerShell:

```powershell
.\scripts\generate-keys.ps1
```

## Testes

```powershell
mvn clean test
```

ou:

```powershell
mvn clean verify
```

## Executar localmente

O Quarkus AWS Lambda fornece um mock do ambiente Lambda em dev mode.

```powershell
mvn quarkus:dev
```

Em outro terminal:

```powershell
Invoke-RestMethod `
  -Method Post `
  -Uri "http://localhost:8080" `
  -ContentType "application/json" `
  -Body (Get-Content events/auth-token.json -Raw)
```

Para uma execução completa você precisará de Secrets Manager/credenciais AWS
e de acesso ao PostgreSQL, ou substituir os adapters por versões locais.

## Build da Lambda

```powershell
mvn clean package
```

O `quarkus-amazon-lambda` gera:

```text
target/function.zip
```

Esse é o artefato enviado para AWS Lambda.

## Handler AWS

Não configure o nome da classe `AuthLambda` diretamente no console.

Para JVM Quarkus, use:

```text
io.quarkus.amazon.lambda.runtime.QuarkusStreamHandler::handleRequest
```

O `application.properties` seleciona internamente:

```properties
quarkus.lambda.handler=auth
```

que corresponde a:

```java
@Named("auth")
public class AuthLambda ...
```

## Terraform

Primeiro faça o build:

```powershell
mvn clean package
```

Depois:

```powershell
cd infra\terraform

Copy-Item terraform.tfvars.example terraform.tfvars

terraform init
terraform fmt
terraform validate
terraform plan
terraform apply
```

O Terraform usa:

```text
../../target/function.zip
```

e cria:

- IAM role;
- CloudWatch Log Group;
- Lambda;
- Security Group;
- regra 5432 para PostgreSQL;
- API Gateway HTTP API;
- rota `POST /auth/token`;
- integração API Gateway → Lambda.

## Testar na AWS

```powershell
$URL = terraform output -raw auth_token_url

Invoke-RestMethod `
  -Method Post `
  -Uri $URL `
  -ContentType "application/json" `
  -Body '{"cpf":"52998224725"}'
```

## RDS Proxy

Para produção, configure:

```text
DB_HOST_OVERRIDE
```

com o endpoint do RDS Proxy.

Assim o código continua usando as credenciais do Secret, mas abre a conexão
contra o Proxy.

## Atenção à rede

Como a Lambda está na VPC para acessar PostgreSQL/RDS, ela também precisa
conseguir acessar o AWS Secrets Manager.

A subnet privada deve possuir uma destas opções:

- saída via NAT Gateway; ou
- VPC Interface Endpoint para Secrets Manager.

Sem isso a Function pode conseguir alcançar o RDS, mas falhar ao buscar os
secrets.

## Próxima integração

O próximo passo é ajustar `auth_customer_view` ao banco real do `Mekano-API`
e configurar o Mekano-API para validar:

- assinatura Ed25519;
- `iss=mekano-auth`;
- `aud=mekano-api`;
- `exp`;
- `groups`.
>>>>>>> 9d994c9 (criação do mekano serveless)
