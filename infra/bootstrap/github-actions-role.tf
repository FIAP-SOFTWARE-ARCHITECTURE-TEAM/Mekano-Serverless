# Role única de deploy do CI/CD. O nome é o mesmo usado em
# .github/workflows/deploy.yml e IAM_README.md (AWS_ROLE_ARN).
# Fonte canônica da trust: infra/iam/trust-policy.json (sub por branch
# develop/main; o workflow não usa GitHub Environment). O OIDC provider
# já consta no próprio JSON, por isso não há variáveis neste módulo.
resource "aws_iam_role" "github_actions_serverless" {
  name               = "mekano-lambda-auth-github-actions"
  assume_role_policy = file("${path.module}/../iam/trust-policy.json")
}

# Fonte canônica da policy: infra/iam/deploy-policy.json (IAM_README.md).
# Este recurso apenas a lê, para a role e o JSON não divergirem.
resource "aws_iam_role_policy" "github_actions_serverless" {
  name   = "mekano-serverless-deploy"
  role   = aws_iam_role.github_actions_serverless.id
  policy = file("${path.module}/../iam/deploy-policy.json")
}

output "github_actions_role_arn" {
  value = aws_iam_role.github_actions_serverless.arn
}
