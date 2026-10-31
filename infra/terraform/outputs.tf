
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
  value       = data.aws_db_instance.mekano.address
}
