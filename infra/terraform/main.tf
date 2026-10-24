locals {
  resource_name = "${var.project_name}-${var.lambda_prefix}-${var.environment}"

  common_tags = {
    Project     = var.project_name
    Environment = var.environment
    Component   = var.lambda_prefix
    ManagedBy   = "terraform"
    Repository  = "Mekano-Serverless"
  }
}

# ============================================================
# CloudWatch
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

resource "aws_iam_role_policy" "secrets" {
  name = "${local.resource_name}-secrets-policy"
  role = aws_iam_role.auth_lambda.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Action = [
        "secretsmanager:GetSecretValue"
      ]
      Resource = [
        var.db_secret_arn,
        var.jwt_private_key_secret_arn
      ]
    }]
  })
}

# ============================================================
# Security Group exclusivo da Lambda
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

# Permite que a Lambda acesse o PostgreSQL criado pelo Mekano-API.
#
# IMPORTANTE:
# O SG do RDS no Mekano-API não deve continuar gerenciando regras
# de ingress inline no mesmo aws_security_group se regras externas
# forem utilizadas por outro state. Prefira
# aws_vpc_security_group_ingress_rule no Mekano-API também.
resource "aws_vpc_security_group_ingress_rule" "postgres_from_lambda" {
  security_group_id            = local.rds_security_group_id
  referenced_security_group_id = aws_security_group.auth_lambda.id

  from_port   = 5432
  to_port     = 5432
  ip_protocol = "tcp"

  description = "PostgreSQL access from ${local.resource_name}"
}

# ============================================================
# Lambda Quarkus
# ============================================================

resource "aws_lambda_function" "auth" {
  function_name = local.resource_name
  role          = aws_iam_role.auth_lambda.arn

  filename         = var.lambda_zip_path
  source_code_hash = filebase64sha256(var.lambda_zip_path)

  runtime = "java17"

  # Handler do runtime JVM do quarkus-amazon-lambda.
  handler = "io.quarkus.amazon.lambda.runtime.QuarkusStreamHandler::handleRequest"

  memory_size = 512
  timeout     = 15

  vpc_config {
    subnet_ids         = data.aws_subnets.private.ids
    security_group_ids = [aws_security_group.auth_lambda.id]
  }

  environment {
    variables = {
      DB_SECRET_ARN              = var.db_secret_arn
      JWT_PRIVATE_KEY_SECRET_ARN = var.jwt_private_key_secret_arn

      # O endpoint é obtido dinamicamente do RDS atual criado pelo Mekano-API.
      # Assim uma recriação do RDS não exige atualizar Variable no GitHub.
      DB_HOST_OVERRIDE = data.aws_db_instance.mekano.address

      JWT_ISSUER      = var.jwt_issuer
      JWT_AUDIENCE    = var.jwt_audience
      JWT_TTL_SECONDS = "900"
      JWT_KEY_ID      = "mekano-ed25519-01"
      ACTIVE_STATUSES = "ATIVO,ACTIVE"
    }
  }

  depends_on = [
    aws_cloudwatch_log_group.auth,
    aws_iam_role_policy_attachment.vpc_access,
    aws_iam_role_policy.secrets,
    aws_vpc_security_group_ingress_rule.postgres_from_lambda
  ]

  tags = local.common_tags
}

# ============================================================
# API Gateway HTTP API
# ============================================================

resource "aws_apigatewayv2_api" "auth" {
  name          = "${local.resource_name}-http-api"
  protocol_type = "HTTP"

  cors_configuration {
    allow_origins = var.cors_allowed_origins
    allow_methods = ["POST", "OPTIONS"]
    allow_headers = ["Content-Type", "Authorization"]
    max_age       = 3600
  }

  tags = local.common_tags
}

resource "aws_apigatewayv2_integration" "auth" {
  api_id = aws_apigatewayv2_api.auth.id

  integration_type       = "AWS_PROXY"
  integration_uri        = aws_lambda_function.auth.invoke_arn
  integration_method     = "POST"
  payload_format_version = "2.0"
}

resource "aws_apigatewayv2_route" "auth_token" {
  api_id = aws_apigatewayv2_api.auth.id

  route_key = "POST /auth/token"
  target    = "integrations/${aws_apigatewayv2_integration.auth.id}"
}

resource "aws_apigatewayv2_stage" "default" {
  api_id = aws_apigatewayv2_api.auth.id

  name        = "$default"
  auto_deploy = true

  default_route_settings {
    throttling_burst_limit = 50
    throttling_rate_limit  = 25
  }

  tags = local.common_tags
}

resource "aws_lambda_permission" "api_gateway" {
  statement_id  = "AllowMekanoLambdaAuthApiGateway"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.auth.function_name
  principal     = "apigateway.amazonaws.com"

  source_arn = "${aws_apigatewayv2_api.auth.execution_arn}/*/POST/auth/token"
}
