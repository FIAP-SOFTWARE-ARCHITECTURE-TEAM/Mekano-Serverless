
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

output "mekano_vpc_id" {
  description = "VPC compartilhada criada pelo Mekano-Infrastructure-K8s."
  value       = data.aws_vpc.mekano.id
}

output "mekano_private_subnet_ids" {
  description = "Subnets privadas compartilhadas usadas pela Lambda."
  value       = data.aws_subnets.private.ids
}

output "mekano_rds_address" {
  description = "Endpoint do RDS no mesmo ambiente."
  value       = data.aws_db_instance.registry.address
}

output "auth_api_endpoint" {
  description = "URL base do gateway publico do login (rotas POST /auth/token, /auth/token/equipe e /auth/token/servico)."
  value       = aws_apigatewayv2_api.auth.api_endpoint
}

output "login_attempts_table_name" {
  description = "Tabela DynamoDB do contador de tentativas de login."
  value       = aws_dynamodb_table.login_tentativas.name
}

output "jwt_public_key_secret_name" {
  description = "Segredo (Secrets Manager) onde fica a chave publica JWT lida pelos servicos (RN-063-4)."
  value       = aws_secretsmanager_secret.jwt_public_key.name
}

output "auth_secret_names" {
  description = "Nomes dos segredos (sem valores) que o operador deve preencher fora do repositorio."
  value = concat(
    [
      aws_secretsmanager_secret.jwt_private_key.name,
      aws_secretsmanager_secret.jwt_public_key.name,
      aws_secretsmanager_secret.registry_db_readonly.name,
      aws_secretsmanager_secret.login_hmac.name
    ],
    [for secret in aws_secretsmanager_secret.service : secret.name]
  )
}

output "vpc_endpoint_ids" {
  description = "Endpoints de VPC da Lambda (DynamoDB gateway e Secrets Manager interface)."
  value = {
    dynamodb       = aws_vpc_endpoint.dynamodb.id
    secretsmanager = aws_vpc_endpoint.secretsmanager.id
  }
}
