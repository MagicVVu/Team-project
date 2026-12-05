# Explicit project-owner activation: reuse the existing encrypted local Jev key.
# Only an RSA-OAEP envelope crosses the local child-process boundary.
[CmdletBinding()]
param([string]$Python = 'D:/python/python3.13.5/python.exe')
$ErrorActionPreference = 'Stop'
$jevKeyPath = Join-Path $PSScriptRoot '../agent/jev/.cache/credentials/typesafe-api-key.dpapi'
$jevTransferScript = Join-Path $PSScriptRoot 'configure_jev_server.py'
$jevPlainBytes = $null
$jevRsa = $null
try {
    Add-Type -AssemblyName System.Security
    $jevProtectedText = [IO.File]::ReadAllText($jevKeyPath).Trim()
    if (-not $jevProtectedText.StartsWith('JEV-DPAPI-1:')) { throw 'Invalid encrypted Jev credential format' }
    $jevEncryptedBytes = [Convert]::FromBase64String($jevProtectedText.Substring(12))
    $jevPlainBytes = [Security.Cryptography.ProtectedData]::Unprotect($jevEncryptedBytes, $null, [Security.Cryptography.DataProtectionScope]::CurrentUser)
    $jevPublic = & $Python $jevTransferScript prepare | ConvertFrom-Json
    if ($LASTEXITCODE -ne 0) { throw 'Server transfer preparation failed' }
    $jevRsa = [Security.Cryptography.RSA]::Create()
    $jevPublicBytes = [Convert]::FromBase64String($jevPublic.public_key_spki)
    $jevBytesRead = 0
    $jevRsa.ImportSubjectPublicKeyInfo($jevPublicBytes, [ref]$jevBytesRead)
    $jevEnvelope = [Convert]::ToBase64String($jevRsa.Encrypt($jevPlainBytes, [Security.Cryptography.RSAEncryptionPadding]::OaepSHA256))
    & $Python $jevTransferScript install --ciphertext $jevEnvelope
    if ($LASTEXITCODE -ne 0) { throw 'Server credential installation failed' }
} finally {
    if ($null -ne $jevPlainBytes) { [Array]::Clear($jevPlainBytes, 0, $jevPlainBytes.Length) }
    if ($null -ne $jevRsa) { $jevRsa.Dispose() }
}
