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
  description = "Ambiente do deploy. Valores permitidos: dev ou prod."

  validation {
    condition     = contains(["dev", "prod"], var.environment)
    error_message = "environment deve ser dev ou prod."
  }
}

variable "lambda_zip_path" {
  type    = string
  default = "../../target/function.zip"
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
