# ============================================================
# Gateway publico do login (RN-062-5; ADR-019, ADR-020)
#
# Rotas: POST /auth/token (cliente, decidida) e as propostas
# POST /auth/token/equipe e POST /auth/token/servico.
# ============================================================

resource "aws_apigatewayv2_api" "auth" {
  name          = "${local.resource_name}-api"
  protocol_type = "HTTP"
  description   = "Gateway publico da funcao de login do Mekano."

  tags = local.common_tags
}

resource "aws_apigatewayv2_integration" "auth" {
  api_id                 = aws_apigatewayv2_api.auth.id
  integration_type       = "AWS_PROXY"
  integration_method     = "POST"
  integration_uri        = aws_lambda_function.auth.invoke_arn
  payload_format_version = "2.0"
}

resource "aws_apigatewayv2_route" "token_cliente" {
  api_id    = aws_apigatewayv2_api.auth.id
  route_key = "POST /auth/token"
  target    = "integrations/${aws_apigatewayv2_integration.auth.id}"
}

resource "aws_apigatewayv2_route" "token_equipe" {
  api_id    = aws_apigatewayv2_api.auth.id
  route_key = "POST /auth/token/equipe"
  target    = "integrations/${aws_apigatewayv2_integration.auth.id}"
}

resource "aws_apigatewayv2_route" "token_servico" {
  api_id    = aws_apigatewayv2_api.auth.id
  route_key = "POST /auth/token/servico"
  target    = "integrations/${aws_apigatewayv2_integration.auth.id}"
}

resource "aws_apigatewayv2_stage" "default" {
  api_id      = aws_apigatewayv2_api.auth.id
  name        = "$default"
  auto_deploy = true

  default_route_settings {
    throttling_rate_limit  = var.api_throttle_rate_limit
    throttling_burst_limit = var.api_throttle_burst_limit
  }

  tags = local.common_tags
}

resource "aws_lambda_permission" "api_gateway" {
  statement_id  = "AllowInvokeFromAuthApi"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.auth.function_name
  principal     = "apigateway.amazonaws.com"
  source_arn    = "${aws_apigatewayv2_api.auth.execution_arn}/*/*"
}
