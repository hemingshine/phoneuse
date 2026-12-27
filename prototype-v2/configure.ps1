$ErrorActionPreference='Stop'
$folder=(Join-Path $PSScriptRoot 'build-local')
New-Item -ItemType Directory -Force $folder|Out-Null
$key=Read-Host 'DeepSeek API key' -AsSecureString
if($key.Length -lt 16){throw 'Missing key'}
$key | ConvertFrom-SecureString | Set-Content "$folder\deepseek.dpapi" -Encoding ascii
