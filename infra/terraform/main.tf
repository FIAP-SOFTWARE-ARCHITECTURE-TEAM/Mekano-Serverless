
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
# Os secrets NÃO são gerenciados pelo Terraform.
# O GitHub Actions injeta as variáveis de runtime após o apply.
# Isso evita manter DB_PASSWORD/JWT_PRIVATE_KEY no código Terraform.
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

  # O workflow configura o environment depois do apply.
  lifecycle {
    ignore_changes = [environment]
  }

  depends_on = [
    aws_cloudwatch_log_group.auth,
    aws_iam_role_policy_attachment.vpc_access
  ]

  tags = local.common_tags
}

# IMPORTANTE:
# Não existe API Gateway neste repositório.
# O Gateway compartilhado pertence ao Mekano-Infrastructure-K8s.
