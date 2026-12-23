
# ============================================================
# Infraestrutura compartilhada
#
# O Mekano-Serverless NÃO cria VPC nem subnets, e não acessa banco (ADR-025).
# Ele usa a mesma VPC criada pelo Mekano-Infrastructure-K8s.
# ============================================================

data "aws_vpc" "mekano" {
  filter {
    name   = "tag:Name"
    values = [var.vpc_name]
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

# Route tables explícitas das sub-redes da Lambda (rotas do endpoint gateway do DynamoDB).
data "aws_route_tables" "private" {
  vpc_id = data.aws_vpc.mekano.id

  filter {
    name   = "association.subnet-id"
    values = data.aws_subnets.private.ids
  }
}
