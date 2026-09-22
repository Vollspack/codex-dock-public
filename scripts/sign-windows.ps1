# Optional Authenticode step. Uses an existing verified identity; creates no certificate.
param(
 [Parameter(Mandatory=$true)][string]$File,
 [Parameter(Mandatory=$true)][ValidatePattern('^[A-Fa-f0-9]{40}$')][string]$Thumbprint,
 [string]$TimestampServer = 'http://timestamp.digicert.com'
)
$ErrorActionPreference = 'Stop'
$target = (Resolve-Path -LiteralPath $File).Path
if ([IO.Path]::GetExtension($target) -ne '.exe') { throw 'Expected an EXE release artifact.' }
$cert = Get-ChildItem Cert:\CurrentUser\My -CodeSigningCert | Where-Object { $_.Thumbprint -eq $Thumbprint }
if (!$cert -or !$cert.HasPrivateKey -or $cert.NotAfter -lt (Get-Date)) { throw 'Usable code-signing certificate not found in CurrentUser\My.' }
$chain = New-Object System.Security.Cryptography.X509Certificates.X509Chain
try {
 if (!$chain.Build($cert)) { throw 'Code-signing certificate does not chain to a trusted issuer.' }
} finally { $chain.Dispose() }
$result = Set-AuthenticodeSignature -LiteralPath $target -Certificate $cert -HashAlgorithm SHA256 -TimestampServer $TimestampServer
if ($result.Status -ne 'Valid') { throw "Authenticode signature verification failed: $($result.Status)" }
$verified = Get-AuthenticodeSignature -LiteralPath $target
if ($verified.Status -ne 'Valid' -or !$verified.TimeStamperCertificate) { throw 'Valid timestamped Authenticode signature required.' }
Write-Output 'Windows Authenticode signature and timestamp verified.'
