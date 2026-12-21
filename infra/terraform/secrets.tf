# ============================================================
# Secrets Manager (RN-062-4, RN-063-3, RN-063-4, RN-064-2; ADR-019)
#
# O Terraform cria só os CONTEÚDORES dos segredos. Os valores são gravados
# fora do repositório e fora do state (aws secretsmanager put-secret-value,
# feito pelo operador), para que nada sensível apareça aqui.
# ============================================================

locals {
  secret_prefix = "${var.project_name}/${var.environment}/auth"
}

# Chave privada Ed25519 do JWT (PEM PKCS8; texto puro ou Base64).
resource "aws_secretsmanager_secret" "jwt_private_key" {
  name                    = "${local.secret_prefix}/jwt-private-key"
  description             = "Chave privada Ed25519 usada pela funcao de login para assinar os JWT."
  recovery_window_in_days = 7

  tags = local.common_tags
}

# Chave publica correspondente, lida pelos 5 servicos para validar tokens (RN-063-4).
resource "aws_secretsmanager_secret" "jwt_public_key" {
  name                    = "${local.secret_prefix}/jwt-public-key"
  description             = "Chave publica Ed25519 compartilhada com os servicos para validar tokens de cliente, equipe e servico."
  recovery_window_in_days = 7

  tags = local.common_tags
}

# Credencial SOMENTE LEITURA do banco do Registry: JSON {"username": "...", "password": "..."}.
resource "aws_secretsmanager_secret" "registry_db_readonly" {
  name                    = "${local.secret_prefix}/registry-db-readonly"
  description             = "Credencial somente leitura do banco do Registry usada pela funcao de login."
  recovery_window_in_days = 7

  tags = local.common_tags
}

# Segredo do HMAC-SHA256 das chaves do contador de tentativas (RN-064-2).
resource "aws_secretsmanager_secret" "login_hmac" {
  name                    = "${local.secret_prefix}/login-hmac"
  description             = "Segredo do HMAC que anonimiza CPF, usuario e origem no contador de tentativas de login."
  recovery_window_in_days = 7

  tags = local.common_tags
}

# Um segredo por servico (identificador = nome do servico; valor = segredo do servico).
resource "aws_secretsmanager_secret" "service" {
  for_each = toset(var.service_names)

  name                    = "${local.secret_prefix}/servico/${each.value}"
  description             = "Segredo do servico ${each.value} para obter token de servico (RN-063-3)."
  recovery_window_in_days = 7

  tags = merge(local.common_tags, {
    Service = each.value
  })
}
