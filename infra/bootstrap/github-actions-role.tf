variable "github_oidc_provider_arn" {
  type        = string
  description = "ARN do provider OIDC token.actions.githubusercontent.com já existente na conta AWS."
}

variable "github_org" {
  type    = string
  default = "FIAP-SOFTWARE-ARCHITECTURE-TEAM"
}

variable "github_repo" {
  type    = string
  default = "Mekano-Serverless"
}

variable "tf_state_bucket" { type = string }
variable "tf_lock_table"   { type = string }

resource "aws_iam_role" "github_actions_serverless" {
  name = "mekano-lambda-auth-github-actions"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Principal = { Federated = var.github_oidc_provider_arn }
      Action = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringEquals = {
          "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
        }
        StringLike = {
          "token.actions.githubusercontent.com:sub" = [
            "repo:${var.github_org}/${var.github_repo}:ref:refs/heads/develop",
            "repo:${var.github_org}/${var.github_repo}:ref:refs/heads/main"
          ]
        }
      }
    }]
  })
}

resource "aws_iam_role_policy" "github_actions_serverless" {
  name = "mekano-serverless-deploy"
  role = aws_iam_role.github_actions_serverless.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid = "TerraformStateS3", Effect = "Allow",
        Action = ["s3:GetObject","s3:PutObject","s3:DeleteObject","s3:ListBucket"],
        Resource = ["arn:aws:s3:::${var.tf_state_bucket}","arn:aws:s3:::${var.tf_state_bucket}/*"]
      },
      {
        Sid = "TerraformLock", Effect = "Allow",
        Action = ["dynamodb:GetItem","dynamodb:PutItem","dynamodb:DeleteItem","dynamodb:DescribeTable"],
        Resource = "arn:aws:dynamodb:*:*:table/${var.tf_lock_table}"
      },
      {
        Sid = "Lambda", Effect = "Allow",
        Action = ["lambda:CreateFunction","lambda:DeleteFunction","lambda:GetFunction","lambda:GetFunctionConfiguration","lambda:UpdateFunctionCode","lambda:UpdateFunctionConfiguration","lambda:AddPermission","lambda:RemovePermission","lambda:GetPolicy","lambda:ListTags","lambda:TagResource","lambda:UntagResource"],
        Resource = "*"
      },
      {
        Sid = "ApiGateway", Effect = "Allow", Action = ["apigateway:*"], Resource = "*"
      },
      {
        Sid = "Ec2Networking", Effect = "Allow",
        Action = ["ec2:CreateSecurityGroup","ec2:DeleteSecurityGroup","ec2:AuthorizeSecurityGroupIngress","ec2:AuthorizeSecurityGroupEgress","ec2:RevokeSecurityGroupIngress","ec2:RevokeSecurityGroupEgress","ec2:CreateTags","ec2:DeleteTags","ec2:DescribeVpcs","ec2:DescribeSubnets","ec2:DescribeSecurityGroups","ec2:DescribeNetworkInterfaces"],
        Resource = "*"
      },
      {
        Sid = "IamForLambda", Effect = "Allow",
        Action = ["iam:CreateRole","iam:DeleteRole","iam:GetRole","iam:PassRole","iam:PutRolePolicy","iam:GetRolePolicy","iam:DeleteRolePolicy","iam:AttachRolePolicy","iam:DetachRolePolicy","iam:ListAttachedRolePolicies","iam:ListRolePolicies","iam:TagRole","iam:UntagRole"],
        Resource = "*"
      },
      {
        Sid = "CloudWatchLogs", Effect = "Allow",
        Action = ["logs:CreateLogGroup","logs:DeleteLogGroup","logs:DescribeLogGroups","logs:ListTagsForResource","logs:PutRetentionPolicy","logs:TagResource","logs:UntagResource"],
        Resource = "*"
      }
    ]
  })
}

output "github_actions_role_arn" {
  value = aws_iam_role.github_actions_serverless.arn
}
