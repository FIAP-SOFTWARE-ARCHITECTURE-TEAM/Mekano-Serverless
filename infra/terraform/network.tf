# ============================================================
# Rede da Lambda (A1)
#
# A Lambda roda em sub-redes privadas, sem garantia de saída para a internet.
# Os endpoints abaixo dão acesso privado ao DynamoDB (gateway) e ao Secrets
# Manager (interface), sem NAT e sem SSM (ADR-021, CR-009).
# ============================================================

resource "aws_security_group" "vpc_endpoints" {
  name        = "${local.resource_name}-vpce-sg"
  description = "Endpoint de interface do Secrets Manager: entrada 443 so da Lambda de autenticacao"
  vpc_id      = data.aws_vpc.mekano.id

  ingress {
    description     = "HTTPS da Lambda de autenticacao"
    from_port       = 443
    to_port         = 443
    protocol        = "tcp"
    security_groups = [aws_security_group.auth_lambda.id]
  }

  tags = merge(local.common_tags, {
    Name = "${local.resource_name}-vpce-sg"
  })
}

resource "aws_vpc_endpoint" "dynamodb" {
  vpc_id            = data.aws_vpc.mekano.id
  service_name      = "com.amazonaws.${var.aws_region}.dynamodb"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = data.aws_route_tables.private.ids

  lifecycle {
    precondition {
      condition     = length(data.aws_route_tables.private.ids) > 0
      error_message = "Nenhuma route table associada explicitamente as sub-redes privadas; o endpoint gateway do DynamoDB ficaria sem rota."
    }
  }

  tags = merge(local.common_tags, {
    Name = "${local.resource_name}-dynamodb-vpce"
  })
}

resource "aws_vpc_endpoint" "secretsmanager" {
  vpc_id              = data.aws_vpc.mekano.id
  service_name        = "com.amazonaws.${var.aws_region}.secretsmanager"
  vpc_endpoint_type   = "Interface"
  subnet_ids          = data.aws_subnets.private.ids
  security_group_ids  = [aws_security_group.vpc_endpoints.id]
  private_dns_enabled = true

  tags = merge(local.common_tags, {
    Name = "${local.resource_name}-secretsmanager-vpce"
  })
}
