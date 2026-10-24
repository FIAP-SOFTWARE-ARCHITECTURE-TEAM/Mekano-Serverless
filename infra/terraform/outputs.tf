output "environment" {
  description = "Ambiente provisionado."
  value       = var.environment
}

output "auth_lambda_name" {
  description = "Nome da Lambda de autenticacao."
  value       = aws_lambda_function.auth.function_name
}

output "auth_lambda_security_group_id" {
  description = "Security Group exclusivo da Lambda."
  value       = aws_security_group.auth_lambda.id
}

output "auth_api_base_url" {
  description = "URL base do API Gateway da autenticacao."
  value       = aws_apigatewayv2_api.auth.api_endpoint
}

output "auth_token_url" {
  description = "Endpoint POST /auth/token."
  value       = "${aws_apigatewayv2_api.auth.api_endpoint}/auth/token"
}

output "mekano_vpc_id" {
  description = "VPC descoberta a partir da infraestrutura do Mekano-API."
  value       = data.aws_vpc.mekano.id
}

output "mekano_private_subnet_ids" {
  description = "Subnets privadas descobertas a partir do Mekano-API."
  value       = data.aws_subnets.private.ids
}

output "mekano_rds_address" {
  description = "Endpoint do RDS criado pelo Mekano-API."
  value       = data.aws_db_instance.mekano.address
}

output "mekano_rds_security_group_id" {
  description = "Security Group ativo associado ao RDS Mekano."
  value       = local.rds_security_group_id
}
