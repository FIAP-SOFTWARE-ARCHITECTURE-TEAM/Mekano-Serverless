# IAM - Mekano Serverless

Esta pasta versiona a configuração IAM usada pelo CI/CD do `Mekano-Serverless`.

## Estrutura

```text
infra/
└── iam/
    ├── trust-policy.json
    └── deploy-policy.json

scripts/
├── export-iam.sh
├── apply-iam.sh
└── validate-iam.sh
```

## Por que a role OIDC não é criada pelo Terraform principal?

O workflow do `Mekano-Serverless` precisa assumir a role
`mekano-lambda-auth-github-actions` **antes** de executar `terraform plan/apply`.

Criar essa mesma role dentro do Terraform executado por ela gera uma dependência
circular de bootstrap.

Por isso:

1. o OIDC Provider e a role GitHub Actions são bootstrap da conta;
2. a trust relationship real é exportada e versionada no projeto;
3. a policy de permissões de deploy é versionada no projeto;
4. o Terraform principal continua criando apenas os recursos de runtime.

## 1. Exportar a trust policy real

A role já criada e validada na AWS deve ser a fonte de verdade inicial.

Na raiz do repositório:

```bash
chmod +x scripts/*.sh
./scripts/export-iam.sh
```

Isso sobrescreve:

```text
infra/iam/trust-policy.json
```

com a trust relationship REAL da AWS.

Depois revise:

```bash
cat infra/iam/trust-policy.json
```

O arquivo não contém senha, access key nem secret key e pode ser versionado.

## 2. Aplicar permissões da role

```bash
./scripts/apply-iam.sh
```

Esse script:

- atualiza a trust relationship a partir do arquivo versionado;
- cria/atualiza a policy inline `MekanoServerlessDeploy`;
- mantém a role `mekano-lambda-auth-github-actions`.

## 3. Validar

```bash
./scripts/validate-iam.sh
```

Valida:

- OIDC Provider do GitHub;
- role GitHub Actions;
- trust relationship;
- policies inline;
- policies gerenciadas anexadas.

## 4. GitHub Variable

A variável do repositório deve apontar para:

```text
AWS_ROLE_ARN=arn:aws:iam::070165420894:role/mekano-lambda-auth-github-actions
```

Caminho:

```text
GitHub
→ Mekano-Serverless
→ Settings
→ Secrets and variables
→ Actions
→ Variables
```

## 5. Permissões cobertas pela deploy-policy

A policy permite ao Terraform do Serverless:

- consultar VPC, subnets, SGs e RDS;
- consultar metadados dos Secrets;
- criar/alterar SG da Lambda;
- criar/alterar Lambda;
- criar/alterar API Gateway;
- criar/alterar CloudWatch Log Group;
- criar/alterar a IAM runtime role da Lambda;
- executar `iam:PassRole` somente para roles `mekano-lambda-auth-*`;
- ler/gravar o state do Serverless no S3.

O acesso ao conteúdo dos Secrets é dado à **runtime role da Lambda** pelo Terraform,
não à role do GitHub Actions.

## 6. Fluxo

```text
GitHub Actions
      |
      | OIDC
      v
mekano-lambda-auth-github-actions
      |
      | Terraform
      v
Lambda / API Gateway / SG / Logs / Runtime IAM
```
