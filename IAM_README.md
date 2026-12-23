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

- consultar VPC, subnets, route tables, security groups, ENIs e VPC endpoints;
- criar/alterar/remover o Security Group da Lambda e os VPC endpoints (DynamoDB e Secrets Manager);
- criar/alterar/remover a Lambda;
- criar/alterar/remover o CloudWatch Log Group;
- criar/alterar/remover a IAM runtime role da Lambda;
- executar `iam:PassRole` para roles `mekano-auth-*`;
- criar/alterar/remover a tabela DynamoDB `login_tentativas`, os contêineres de segredos `mekano/*/auth/*` e o HTTP API do login;
- ler/gravar o state do Serverless no bucket configurado para Terraform.

O Serverless **não** cria ou gerencia:

- RDS;
- VPC;
- VPC Peering;
- qualquer acesso a banco (o login consulta o Registry por API, ADR-025).

## Fonte canônica

`infra/iam/deploy-policy.json` é a **fonte canônica** da policy de deploy. `infra/bootstrap/github-actions-role.tf` não repete as permissões: lê o JSON com `file()`, então os dois não divergem. Mudou permissão, edite só o JSON e reaplique o bootstrap.

## Role única e reaplicação do bootstrap

Há **uma só** role de deploy: `mekano-lambda-auth-github-actions`. O bootstrap (`infra/bootstrap/github-actions-role.tf`) a cria com a trust lida de `infra/iam/trust-policy.json` (`file()`) e a policy de `infra/iam/deploy-policy.json`. A role antiga `mekano-serverless-github-actions` (trust por `environment:dev`/`pull_request`) deixou de existir no código.

Para reaplicar (operador, credencial administrativa; o CI não consegue, pois a role não se autogerencia):

```bash
cd infra/bootstrap
terraform init
# Se a role já existe na conta (é a que o workflow usa), importe antes do apply:
terraform import aws_iam_role.github_actions_serverless mekano-lambda-auth-github-actions
terraform import aws_iam_role_policy.github_actions_serverless mekano-lambda-auth-github-actions:mekano-serverless-deploy
terraform plan   # confira antes
terraform apply
```

Efeitos do reapply, a conferir no `plan`:

- a trust e a policy inline passam a ser exatamente os JSON versionados (a role existente é sobrescrita; permissões que só existiam fora do JSON são removidas, mas o JSON já cobre o que o workflow usa);
- sem o `import`, o apply falha com `EntityAlreadyExists` e não altera nada (o deploy segue funcionando);
- se o state antigo do bootstrap ainda tiver `mekano-serverless-github-actions`, o plan a destrói; confirme que nenhum fluxo a usa antes de aplicar;
- a policy inline chama-se `mekano-serverless-deploy`; se a role atual usa outro nome de policy inline, o apply cria a nova e a antiga continua anexada até ser removida manualmente.

## Secrets de runtime

Os valores sensíveis ficam no **Secrets Manager** (chave privada do JWT, segredo do HMAC e segredos de serviço). O Terraform cria só os contêineres (`infra/terraform/secrets.tf`) e o operador grava os valores fora do repositório. O workflow não usa mais `DB_USERNAME`, `DB_PASSWORD` nem `JWT_PRIVATE_KEY` do GitHub Secrets (RN-062-4). A role de deploy ganhou permissão para DynamoDB (`login_tentativas`), contêineres de segredos `mekano/*/auth/*`, HTTP API e filtro de métrica.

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
Lambda + SG + Logs + Runtime IAM + DynamoDB + HTTP API + contêineres de segredos

Operador (fora do repositório)
      |
      v
Secrets Manager (valores dos segredos)
      |
      v
Lambda (leitura em runtime)
```

## Dependências

Antes do deploy DEV/PROD:

1. a VPC com tag `Name=mekano-vpc` deve existir (ambiente único, ADR-023);
2. a variável `REGISTRY_API_URL` cadastrada no GitHub (ver "REGISTRY_API_URL e ordem de deploy" no README);
3. o Registry publicado com as rotas `/internal/auth/**` e o Service `mekano-registry-internal`;
4. `AWS_ROLE_ARN` e `TF_STATE_BUCKET` devem estar configurados no GitHub;
5. depois do primeiro apply, o operador grava os valores dos segredos listados em `terraform output auth_secret_names`.
