variable "aws_region" {
  type    = string
  default = "us-east-1"
}

variable "project_name" {
  type    = string
  default = "mekano"
}

variable "environment" {
  type        = string
  default     = "dev"
  description = "Sufixo de nomes de recurso (não é um ambiente AWS: ADR-023 define ambiente único). Mantido como dev porque nomes, state key e policy IAM dependem dele; trocar recria recursos. Valores permitidos: dev ou prod."

  validation {
    condition     = contains(["dev", "prod"], var.environment)
    error_message = "environment deve ser dev ou prod."
  }
}

variable "lambda_zip_path" {
  type    = string
  default = "../../target/function.zip"
}

variable "vpc_name" {
  type        = string
  default     = "mekano-vpc"
  description = "Tag Name da VPC compartilhada (ADR-021, CR-009). Ambiente único (ADR-023): sem filtro de ambiente."
}

variable "registry_db_identifier" {
  type        = string
  description = "Identificador do RDS do Registry (RN-062-3), obrigatório e sem padrão. O Registry cria mekano-registry-service-prod-db."
}

variable "registry_db_name" {
  type        = string
  default     = "mekano_registry"
  description = "Nome do banco do Registry lido pela função de login."
}

variable "service_names" {
  type        = list(string)
  default     = ["execution", "registry", "billing", "os", "supplies-purchase", "estoque"]
  description = "Serviços que podem pedir token de serviço (RN-063-3). Um segredo no Secrets Manager por serviço."
}

variable "login_max_attempts" {
  type        = number
  default     = 5
  description = "Tentativas erradas antes do bloqueio (RN-064)."
}

variable "login_lock_minutes" {
  type        = number
  default     = 15
  description = "Duração do bloqueio em minutos (RN-064)."
}

variable "api_throttle_rate_limit" {
  type        = number
  default     = 20
  description = "Requisições por segundo na rota pública de login (camada extra além do limite por tentativas)."
}

variable "api_throttle_burst_limit" {
  type        = number
  default     = 40
  description = "Rajada permitida na rota pública de login."
}
