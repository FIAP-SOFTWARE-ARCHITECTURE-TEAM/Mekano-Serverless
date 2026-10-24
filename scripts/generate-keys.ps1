$ErrorActionPreference = "Stop"

New-Item -ItemType Directory -Force -Path ".keys" | Out-Null

openssl genpkey `
  -algorithm Ed25519 `
  -out ".keys\jwt-private.pem"

openssl pkey `
  -in ".keys\jwt-private.pem" `
  -pubout `
  -out ".keys\jwt-public.pem"

Write-Host "Chaves geradas em .keys/"
Write-Host "NUNCA versione jwt-private.pem."
