variable "aws_region" {
  type    = string
  default = "us-east-1"
}

variable "project_name" {
  type    = string
  default = "mekano"
}

variable "lambda_prefix" {
  type        = string
  default     = "lambda-auth"
  description = "Prefixo exclusivo dos recursos da Lambda para evitar conflito com o Mekano-API."
}

variable "environment" {
  type    = string
  default = "dev"
}

variable "lambda_zip_path" {
  type    = string
  default = "../../target/function.zip"
}

# O ARN pode apontar para um secret persistente.
# O host do banco NÃO precisa estar atualizado no secret, pois
# DB_HOST_OVERRIDE recebe dinamicamente o endpoint do RDS atual.
variable "db_secret_arn" {
  type        = string
  description = "ARN do secret com credenciais do PostgreSQL Mekano."
}

variable "jwt_private_key_secret_arn" {
  type        = string
  description = "ARN do secret que contém a chave privada Ed25519 usada para assinar o JWT."
}

variable "jwt_issuer" {
  type    = string
  default = "mekano-auth"
}

variable "jwt_audience" {
  type    = string
  default = "mekano-api"
}

variable "cors_allowed_origins" {
  type    = list(string)
  default = ["*"]
}
