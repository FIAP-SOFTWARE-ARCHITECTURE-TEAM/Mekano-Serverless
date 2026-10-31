
# ============================================================
# Infraestrutura compartilhada
#
# O Mekano-Serverless NÃO cria VPC, subnets ou RDS.
# Ele usa a mesma VPC criada pelo Mekano-Infrastructure-K8s.
# ============================================================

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

  filter {
    name   = "tag:kubernetes.io/role/internal-elb"
    values = ["1"]
  }
}

# O RDS deve estar na MESMA VPC compartilhada.
data "aws_db_instance" "mekano" {
  db_instance_identifier = "${var.project_name}-${var.environment}"
}
