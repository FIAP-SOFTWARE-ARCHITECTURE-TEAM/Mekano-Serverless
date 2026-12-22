param(
    [string]$Region = "us-east-1",
    [string]$Environment = "dev"
)

$ErrorActionPreference = "Stop"

# Mesmos caminhos de infra/terraform/secrets.tf.
$PrivateSecretName = "mekano/$Environment/auth/jwt-private-key"
$PublicSecretName = "mekano/$Environment/auth/jwt-public-key"
$KeysDir = ".keys"
$PrivateKey = "$KeysDir\jwt-private.pem"
$PublicKey = "$KeysDir\jwt-public.pem"

Write-Host "========================================"
Write-Host "Mekano - Geracao de chave JWT Ed25519"
Write-Host "Environment: $Environment"
Write-Host "Region:      $Region"
Write-Host "Segredos:    $PrivateSecretName"
Write-Host "             $PublicSecretName"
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
# Os segredos sao criados pelo Terraform (secrets.tf). O script so grava
# valores: criar o segredo aqui faria o proximo apply falhar.
# Conferido antes de gerar as chaves, para nao deixar um par pela metade.
# ------------------------------------------------------------

Write-Host ""
Write-Host "Verificando segredos no AWS Secrets Manager..."

foreach ($Name in @($PrivateSecretName, $PublicSecretName)) {

    # No Windows PowerShell 5.1, stderr redirecionado com "Stop" interrompe o script.
    $ErrorActionPreference = "Continue"
    aws secretsmanager describe-secret --secret-id $Name --region $Region 2>$null | Out-Null
    $Found = ($LASTEXITCODE -eq 0)
    $ErrorActionPreference = "Stop"

    if (-not $Found) {
        throw "Segredo $Name nao encontrado. Aplique o Terraform deste repositorio (deploy) antes de rodar o script."
    }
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
# Gravar as duas chaves (file:// para o conteudo nao passar pela linha de comando)
# ------------------------------------------------------------

$Pairs = @(
    @{ Name = $PrivateSecretName; File = $PrivateKey },
    @{ Name = $PublicSecretName; File = $PublicKey }
)

foreach ($Pair in $Pairs) {

    Write-Host ""
    Write-Host "Gravando $($Pair.Name)..."

    aws secretsmanager put-secret-value `
        --secret-id $Pair.Name `
        --secret-string "file://$($Pair.File)" `
        --region $Region | Out-Host

    if ($LASTEXITCODE -ne 0) {
        throw "Falha ao gravar $($Pair.Name) no Secrets Manager."
    }
}

Write-Host ""
Write-Host "========================================"
Write-Host "Configuracao concluida."
Write-Host ""
Write-Host "Segredos gravados:"
Write-Host $PrivateSecretName
Write-Host $PublicSecretName
Write-Host ""
Write-Host "Copia local em $KeysDir (ignorada pelo git). Apague apos o uso."
Write-Host "A chave privada NAO deve ser versionada."
Write-Host "========================================"
