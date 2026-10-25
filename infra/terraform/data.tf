# ============================================================
# Infraestrutura compartilhada criada pelo Mekano-API
# ============================================================
#
# O Mekano-Serverless NÃO cria VPC, subnets ou RDS.
# Esses recursos são descobertos dinamicamente de acordo com
# var.environment:
#
#   develop -> dev
#   main    -> prod
#
# O Mekano-API deve provisionar os recursos compartilhados
# antes do deploy do Mekano-Serverless.

data "aws_vpc" "mekano" {
  filter {
    name   = "tag:Project"
    values = [var.project_name]
  }

  filter {
    name   = "tag:Environment"
    values = [var.environment]
  }

  filter {
    name   = "state"
    values = ["available"]
  }
}

data "aws_subnets" "private" {
  filter {
    name   = "vpc-id"
    values = [data.aws_vpc.mekano.id]
  }

  # Tag aplicada pelo módulo VPC do Mekano-API.
  filter {
    name   = "tag:kubernetes.io/role/internal-elb"
    values = ["1"]
  }
}

data "aws_db_instance" "mekano" {
  db_instance_identifier = "${var.project_name}-${var.environment}"
}

# Secret criado pelo Terraform do Mekano-API.
data "aws_secretsmanager_secret" "database" {
  name = "mekano/${var.environment}/database"
}

# Secret persistente da chave privada de assinatura JWT.
data "aws_secretsmanager_secret" "jwt_private_key" {
  name = "mekano/lambda-auth/${var.environment}/jwt-private-key"
}

locals {
  # aws_db_instance.vpc_security_groups é uma lista de objetos.
  # Cada objeto possui vpc_security_group_id e status.
  active_rds_security_group_ids = [
    for sg in data.aws_db_instance.mekano.vpc_security_groups :
    sg.vpc_security_group_id
    if sg.status == "active"
  ]

  # O desenho do Mekano espera um único SG ativo para o RDS.
  rds_security_group_id = one(local.active_rds_security_group_ids)
}
