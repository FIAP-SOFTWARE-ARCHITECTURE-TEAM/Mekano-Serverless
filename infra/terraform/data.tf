# ============================================================
# Infraestrutura compartilhada criada pelo Mekano-API
# ============================================================
#
# O Mekano-Serverless NÃO cria VPC, subnets ou RDS.
# Esses recursos são descobertos dinamicamente após o
# provisionamento da infraestrutura principal pelo Mekano-API.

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

  # Tag já aplicada pelo módulo VPC do Mekano-API.
  filter {
    name   = "tag:kubernetes.io/role/internal-elb"
    values = ["1"]
  }
}

data "aws_db_instance" "mekano" {
  db_instance_identifier = "${var.project_name}-${var.environment}"
}

locals {
  rds_security_group_id = tolist(data.aws_db_instance.mekano.vpc_security_group_ids)[0]
}
