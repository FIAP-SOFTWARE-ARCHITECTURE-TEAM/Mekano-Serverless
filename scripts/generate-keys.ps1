param(
    [string]$Region = "us-east-1",
    [string]$Environment = "dev"
)

$ErrorActionPreference = "Stop"

$SecretName = "mekano/lambda-auth/$Environment/jwt-private-key"
$KeysDir = ".keys"
$PrivateKey = "$KeysDir\jwt-private.pem"
$PublicKey = "$KeysDir\jwt-public.pem"

Write-Host "========================================"
Write-Host "Mekano - Geracao de chave JWT Ed25519"
Write-Host "Environment: $Environment"
Write-Host "Region:      $Region"
Write-Host "Secret:      $SecretName"
Write-Host "========================================"

# ------------------------------------------------------------
# Dependencias
# ------------------------------------------------------------

if (-not (Get-Command openssl -ErrorAction SilentlyContinue)) {
    throw "OpenSSL nao encontrado no PATH."
}

if (-not (Get-Command aws -ErrorAction SilentlyContinue)) {
    throw "AWS CLI nao encontrada no PATH."
}

# ------------------------------------------------------------
# Validar autenticacao AWS
# ------------------------------------------------------------

Write-Host ""
Write-Host "Validando acesso AWS..."

aws sts get-caller-identity | Out-Host

if ($LASTEXITCODE -ne 0) {
    throw "Nao foi possivel autenticar na AWS."
}

# ------------------------------------------------------------
# Criar diretorio
# ------------------------------------------------------------

New-Item `
    -ItemType Directory `
    -Force `
    -Path $KeysDir | Out-Null

# ------------------------------------------------------------
# Gerar chave Ed25519
# ------------------------------------------------------------

Write-Host ""
Write-Host "Gerando chave privada Ed25519..."

openssl genpkey `
    -algorithm Ed25519 `
    -out $PrivateKey

if ($LASTEXITCODE -ne 0) {
    throw "Falha ao gerar chave privada."
}

Write-Host "Gerando chave publica..."

openssl pkey `
    -in $PrivateKey `
    -pubout `
    -out $PublicKey

if ($LASTEXITCODE -ne 0) {
    throw "Falha ao gerar chave publica."
}

# ------------------------------------------------------------
# Ler private key
# ------------------------------------------------------------

$PrivateKeyContent = Get-Content `
    -Path $PrivateKey `
    -Raw

# ------------------------------------------------------------
# Verificar se Secret existe
# ------------------------------------------------------------

Write-Host ""
Write-Host "Verificando Secret no AWS Secrets Manager..."

aws secretsmanager describe-secret `
    --secret-id $SecretName `
    --region $Region `
    2>$null | Out-Null

$SecretExists = ($LASTEXITCODE -eq 0)

# ------------------------------------------------------------
# Criar ou atualizar Secret
# ------------------------------------------------------------

if ($SecretExists) {

    Write-Host "Secret existente. Criando nova versao..."

    aws secretsmanager put-secret-value `
        --secret-id $SecretName `
        --secret-string $PrivateKeyContent `
        --region $Region | Out-Host

}
else {

    Write-Host "Secret nao existe. Criando..."

    aws secretsmanager create-secret `
        --name $SecretName `
        --description "Mekano Lambda Auth Ed25519 private key" `
        --secret-string $PrivateKeyContent `
        --region $Region | Out-Host
}

if ($LASTEXITCODE -ne 0) {
    throw "Falha ao gravar chave privada no Secrets Manager."
}

# ------------------------------------------------------------
# Mostrar ARN
# ------------------------------------------------------------

Write-Host ""
Write-Host "Obtendo ARN do Secret..."

$SecretArn = aws secretsmanager describe-secret `
    --secret-id $SecretName `
    --region $Region `
    --query ARN `
    --output text

Write-Host ""
Write-Host "========================================"
Write-Host "Configuracao concluida."
Write-Host ""
Write-Host "Secret:"
Write-Host $SecretName
Write-Host ""
Write-Host "ARN:"
Write-Host $SecretArn
Write-Host ""
Write-Host "Chave publica:"
Write-Host $PublicKey
Write-Host ""
Write-Host "A chave privada NAO deve ser versionada."
Write-Host "========================================"