# IAM - Mekano Serverless

Este repositório versiona a trust policy OIDC e a policy de deploy usadas pelo CI/CD do `Mekano-Serverless`.

## Conta AWS e role

A arquitetura compartilhada usa a conta AWS:

```text
563691830014
```

A variável do GitHub Actions deve apontar para a role:

```text
AWS_ROLE_ARN=arn:aws:iam::563691830014:role/mekano-lambda-auth-github-actions
```

O OIDC Provider esperado é:

```text
arn:aws:iam::563691830014:oidc-provider/token.actions.githubusercontent.com
```

## Trust policy

O arquivo `infra/iam/trust-policy.json` é JSON puro e permite execução a partir das branches:

```text
develop
main
```

O workflow não usa GitHub Environment. Portanto o subject OIDC é baseado em `ref:refs/heads/...`.

## Responsabilidade da role de deploy

A policy `infra/iam/deploy-policy.json` permite ao GitHub Actions:

- consultar VPC, subnets, security groups, ENIs e RDS;
- criar/alterar/remover o Security Group da Lambda;
- criar/alterar/remover a Lambda;
- criar/alterar/remover o CloudWatch Log Group;
- criar/alterar/remover a IAM runtime role da Lambda;
- executar `iam:PassRole` para roles `mekano-auth-*`;
- ler/gravar o state do Serverless no bucket configurado para Terraform.

O Serverless **não** cria ou gerencia:

- API Gateway;
- Secrets Manager;
- RDS;
- VPC;
- VPC Peering;
- regras do Security Group do RDS.

## Secrets de runtime

Os valores sensíveis são mantidos em GitHub Actions Secrets:

```text
DB_USERNAME
DB_PASSWORD
JWT_PRIVATE_KEY
```

O workflow converte o PEM Ed25519 para Base64 e atualiza o environment da Lambda sem imprimir o conteúdo.

## Fluxo

```text
GitHub Actions
      |
      | OIDC
      v
mekano-lambda-auth-github-actions
      |
      | Terraform
      v
Lambda + SG + Logs + Runtime IAM

GitHub Secrets
      |
      v
Lambda Environment
```

## Dependências

Antes do deploy DEV/PROD:

1. a VPC `Project=mekano, Environment=<env>` deve existir;
2. o RDS `mekano-<env>` deve estar na mesma VPC;
3. a view `auth_customer_view` deve existir no banco;
4. `AWS_ROLE_ARN`, `TF_STATE_BUCKET`, `DB_USERNAME`, `DB_PASSWORD` e `JWT_PRIVATE_KEY` devem estar configurados no GitHub.
