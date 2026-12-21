
locals {
  resource_name = "${var.project_name}-auth-${var.environment}"

  common_tags = {
    Project     = var.project_name
    Environment = var.environment
    Component   = "auth"
    ManagedBy   = "terraform"
    Repository  = "Mekano-Serverless"
  }
}

# ============================================================
# CloudWatch Logs da Lambda
# ============================================================

resource "aws_cloudwatch_log_group" "auth" {
  name              = "/aws/lambda/${local.resource_name}"
  retention_in_days = 30

  tags = local.common_tags
}

# ============================================================
# IAM da Lambda
# ============================================================

resource "aws_iam_role" "auth_lambda" {
  name = "${local.resource_name}-role"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Principal = {
        Service = "lambda.amazonaws.com"
      }
      Action = "sts:AssumeRole"
    }]
  })

  tags = local.common_tags
}

resource "aws_iam_role_policy_attachment" "vpc_access" {
  role       = aws_iam_role.auth_lambda.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaVPCAccessExecutionRole"
}

# Permissao minima de runtime (RN-064-2, RN-062-4, RN-063-3):
# - DynamoDB: so GetItem e UpdateItem na tabela de tentativas;
# - Secrets Manager: so leitura dos segredos desta funcao.
resource "aws_iam_role_policy" "auth_runtime" {
  name = "${local.resource_name}-runtime"
  role = aws_iam_role.auth_lambda.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid    = "LoginAttemptsTable"
        Effect = "Allow"
        Action = [
          "dynamodb:GetItem",
          "dynamodb:UpdateItem"
        ]
        Resource = aws_dynamodb_table.login_tentativas.arn
      },
      {
        Sid    = "ReadAuthSecrets"
        Effect = "Allow"
        Action = ["secretsmanager:GetSecretValue"]
        Resource = concat(
          [
            aws_secretsmanager_secret.jwt_private_key.arn,
            aws_secretsmanager_secret.registry_db_readonly.arn,
            aws_secretsmanager_secret.login_hmac.arn
          ],
          [for secret in aws_secretsmanager_secret.service : secret.arn]
        )
      }
    ]
  })
}

# ============================================================
# Security Group da Lambda
#
# A regra de entrada do RDS pertence ao repositório Database.
# O Serverless não altera Security Group criado por outro state.
# ============================================================

resource "aws_security_group" "auth_lambda" {
  name        = "${local.resource_name}-sg"
  description = "Security Group da Lambda de autenticacao Mekano"
  vpc_id      = data.aws_vpc.mekano.id

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = merge(local.common_tags, {
    Name = "${local.resource_name}-sg"
  })
}

# ============================================================
# Lambda
#
# O environment leva só configuração NÃO sensível: host do banco e NOMES dos
# segredos. Credencial do banco, chave privada do JWT, segredo do HMAC e
# segredos de serviço ficam no Secrets Manager (secrets.tf) e a função os lê
# em runtime (RN-062-4).
# ============================================================

resource "aws_lambda_function" "auth" {
  function_name = local.resource_name
  role          = aws_iam_role.auth_lambda.arn

  filename         = var.lambda_zip_path
  source_code_hash = filebase64sha256(var.lambda_zip_path)

  runtime = "java17"
  handler = "io.quarkus.amazon.lambda.runtime.QuarkusStreamHandler::handleRequest"

  memory_size = 512
  timeout     = 15

  vpc_config {
    subnet_ids         = data.aws_subnets.private.ids
    security_group_ids = [aws_security_group.auth_lambda.id]
  }

  environment {
    variables = {
      DB_HOST                   = data.aws_db_instance.registry.address
      DB_PORT                   = "5432"
      DB_NAME                   = var.registry_db_name
      DB_SSL_MODE               = "require"
      DB_CREDENTIALS_SECRET_ID  = aws_secretsmanager_secret.registry_db_readonly.name
      JWT_PRIVATE_KEY_SECRET_ID = aws_secretsmanager_secret.jwt_private_key.name
      JWT_ISSUER                = "mekano-api"
      JWT_AUDIENCE              = "mekano-api"
      JWT_TTL_SECONDS           = "900"
      JWT_KEY_ID                = "mekano-ed25519-01"
      ACTIVE_STATUSES           = "ATIVO,ACTIVE"
      SERVICE_NAMES             = join(",", var.service_names)
      SERVICE_SECRET_PREFIX     = "${local.secret_prefix}/servico/"
      LOGIN_ATTEMPTS_TABLE      = aws_dynamodb_table.login_tentativas.name
      LOGIN_MAX_ATTEMPTS        = tostring(var.login_max_attempts)
      LOGIN_LOCK_MINUTES        = tostring(var.login_lock_minutes)
      LOGIN_HMAC_SECRET_ID      = aws_secretsmanager_secret.login_hmac.name
    }
  }

  depends_on = [
    aws_cloudwatch_log_group.auth,
    aws_iam_role_policy_attachment.vpc_access,
    aws_iam_role_policy.auth_runtime
  ]

  tags = local.common_tags
}

# O gateway publico do login (HTTP API) e declarado em gateway.tf (RN-062-5, ADR-019).
