# ============================================================
# Tentativas de login (RN-064-1; DATA_MODEL §2.6, proposto)
#
# A tabela e da funcao de login e NAO fica no Registry (a credencial dele
# e somente leitura, ADR-012). Chaves e nomes propostos pela spec.
# ============================================================

resource "aws_dynamodb_table" "login_tentativas" {
  name         = "${var.project_name}-${var.environment}-login_tentativas"
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "CHAVE"

  attribute {
    name = "CHAVE"
    type = "S"
  }

  # Remove os itens expirados. O TTL tem atraso: a funcao confere BLOQUEADO_ATE
  # em vez de confiar na remocao.
  ttl {
    attribute_name = "TTL"
    enabled        = true
  }

  server_side_encryption {
    enabled = true
  }

  tags = local.common_tags
}

# Metrica do bloqueio sem dado pessoal: conta a linha LOGIN_BLOCK_STARTED do log da funcao.
resource "aws_cloudwatch_log_metric_filter" "login_block" {
  name           = "${local.resource_name}-login-block"
  log_group_name = aws_cloudwatch_log_group.auth.name
  pattern        = "LOGIN_BLOCK_STARTED"

  metric_transformation {
    name          = "LoginBloqueado"
    namespace     = "Mekano/Auth"
    value         = "1"
    default_value = "0"
  }
}
