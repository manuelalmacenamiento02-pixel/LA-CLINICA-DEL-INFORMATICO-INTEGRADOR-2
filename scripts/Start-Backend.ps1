[CmdletBinding()]
param(
    [string]$DatabaseHost = 'localhost',
    [int]$DatabasePort = 5432,
    [string]$DatabaseName = 'clinica_informatica',
    [string]$DatabaseUser = 'postgres',
    [string]$AdminUsername = 'admin',
    [switch]$ActualizarClave,
    [switch]$ActualizarClaveGroq,
    [switch]$ActualizarClaveGemini,
    [switch]$ActualizarClaveOpenRouter
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$passwordFile = Join-Path $projectRoot '.local\database-password.dpapi'
$groqKeyFile = Join-Path $projectRoot '.local\groq-api-key.dpapi'
$geminiKeyFile = Join-Path $projectRoot '.local\gemini-api-key.dpapi'
$openRouterKeyFile = Join-Path $projectRoot '.local\openrouter-api-key.dpapi'
$javaHomes = @()
if ($env:JAVA_HOME) { $javaHomes += $env:JAVA_HOME }
$javaHomes += Get-ChildItem -Path 'C:\Program Files\Eclipse Adoptium' -Directory -Filter 'jdk-25*' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName
$localJdks = Join-Path $env:LOCALAPPDATA 'Programs\Temurin\jdk-25\PFiles64\Eclipse Adoptium'
$javaHomes += Get-ChildItem -Path $localJdks -Directory -Filter 'jdk-25*' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName
$javaHome = $javaHomes | Where-Object {
    (Test-Path -LiteralPath (Join-Path $_ 'bin\java.exe')) -and
    (Test-Path -LiteralPath (Join-Path $_ 'bin\javac.exe')) -and
    (Select-String -Path (Join-Path $_ 'release') -Pattern '^JAVA_VERSION="25(\.|")' -Quiet)
} | Select-Object -First 1
if (-not $javaHome) {
    throw 'Java 25 is required. Install the bundled JDK from INSTALAR\jdk-25_windows-x64_bin.msi, then run this script again.'
}
function Convert-SecureStringToPlainText([Security.SecureString]$Secret) {
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Secret)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}
function Get-DatabasePassword([string]$Path, [bool]$ForcePrompt) {
    if (-not $ForcePrompt -and (Test-Path -LiteralPath $Path)) {
        try {
            $encrypted = [IO.File]::ReadAllText($Path).Trim()
            return ConvertTo-SecureString -String $encrypted
        } catch {
            throw "No se pudo descifrar la clave guardada. Vuelve a guardarla ejecutando el script con -ActualizarClave."
        }
    }

    $secret = Read-Host "Contraseña PostgreSQL de $DatabaseUser" -AsSecureString
    if ($secret.Length -eq 0) { throw 'La contraseña de PostgreSQL no puede estar vacía.' }
    $directory = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $directory)) {
        New-Item -ItemType Directory -Path $directory | Out-Null
    }
    $encrypted = ConvertFrom-SecureString -SecureString $secret
    [IO.File]::WriteAllText($Path, $encrypted)
    Write-Host 'Contraseña guardada cifrada para este usuario de Windows.'
    return $secret
}
function Get-ProviderApiKey([string]$EnvironmentName, [string]$Path,
    [string]$Prompt, [bool]$ForcePrompt) {
    if (-not $ForcePrompt) {
        $inheritedKey = [Environment]::GetEnvironmentVariable($EnvironmentName, 'Process')
        if (-not [string]::IsNullOrWhiteSpace($inheritedKey)) { return $inheritedKey }

        if (Test-Path -LiteralPath $Path) {
            try {
                $encrypted = [IO.File]::ReadAllText($Path).Trim()
                $secret = ConvertTo-SecureString -String $encrypted
                try { return Convert-SecureStringToPlainText $secret }
                finally { $secret.Dispose() }
            } catch {
                throw "No se pudo descifrar la clave $EnvironmentName guardada. Vuelve a guardarla con el parámetro de actualización correspondiente."
            }
        }
    }

    $secureKey = Read-Host $Prompt -AsSecureString
    if ($secureKey.Length -eq 0) {
        if ($ForcePrompt -and (Test-Path -LiteralPath $Path)) {
            Remove-Item -LiteralPath $Path
        }
        return ''
    }
    $directory = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $directory)) {
        New-Item -ItemType Directory -Path $directory | Out-Null
    }
    $encrypted = ConvertFrom-SecureString -SecureString $secureKey
    [IO.File]::WriteAllText($Path, $encrypted)
    try { $plainKey = Convert-SecureStringToPlainText $secureKey }
    finally { $secureKey.Dispose() }
    Write-Host "$EnvironmentName guardada cifrada para este usuario de Windows."
    return $plainKey
}
$oldValues = @{}
foreach ($key in @(
    'DB_URL','DB_USER','DB_PASSWORD','ADMIN_USERNAME','ADMIN_PASSWORD',
    'AI_PROVIDER','AI_FALLBACK_ENABLED','AI_TIMEOUT_MS','AI_MAX_OUTPUT_TOKENS',
    'GROQ_API_KEY','GROQ_MODEL','GROQ_BASE_URL','GEMINI_API_KEY','GEMINI_MODEL',
    'GEMINI_TIMEOUT_MS','OPENROUTER_API_KEY','OPENROUTER_MODEL','OPENROUTER_BASE_URL',
    'JAVA_HOME','PATH'
)) {
    $oldValues[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
}
$groqApiKey = $null
$databasePassword = $null
$geminiApiKey = $null
$openRouterApiKey = $null
try {
    $env:JAVA_HOME = $javaHome
    $env:PATH = "$(Join-Path $javaHome 'bin');$($oldValues['PATH'])"
    $env:DB_URL = "jdbc:postgresql://${DatabaseHost}:${DatabasePort}/${DatabaseName}"
    $env:DB_USER = $DatabaseUser
    $databasePassword = Get-DatabasePassword -Path $passwordFile -ForcePrompt:$ActualizarClave.IsPresent
    $env:DB_PASSWORD = Convert-SecureStringToPlainText $databasePassword
    $env:ADMIN_USERNAME = $AdminUsername
    $defaults = @{
        AI_PROVIDER = 'groq'
        AI_FALLBACK_ENABLED = 'true'
        AI_TIMEOUT_MS = '15000'
        AI_MAX_OUTPUT_TOKENS = '1600'
        GROQ_MODEL = 'openai/gpt-oss-120b'
        GROQ_BASE_URL = 'https://api.groq.com/openai/v1'
        GEMINI_MODEL = 'gemini-3.8-flash'
        OPENROUTER_MODEL = 'openrouter/free'
        OPENROUTER_BASE_URL = 'https://openrouter.ai/api/v1'
    }
    foreach ($key in $defaults.Keys) {
        if ([string]::IsNullOrWhiteSpace($oldValues[$key])) {
            [Environment]::SetEnvironmentVariable($key, $defaults[$key], 'Process')
        }
    }
    $groqApiKey = Get-ProviderApiKey -EnvironmentName 'GROQ_API_KEY' `
        -Path $groqKeyFile -Prompt 'Clave API de Groq (Enter para continuar sin ese proveedor)' `
        -ForcePrompt:$ActualizarClaveGroq.IsPresent
    $env:GROQ_API_KEY = $groqApiKey
    $geminiApiKey = Get-ProviderApiKey -EnvironmentName 'GEMINI_API_KEY' `
        -Path $geminiKeyFile -Prompt 'Clave API de Gemini (Enter para continuar sin ese proveedor)' `
        -ForcePrompt:$ActualizarClaveGemini.IsPresent
    $env:GEMINI_API_KEY = $geminiApiKey
    $openRouterApiKey = Get-ProviderApiKey -EnvironmentName 'OPENROUTER_API_KEY' `
        -Path $openRouterKeyFile -Prompt 'Clave API de OpenRouter (Enter para continuar sin ese proveedor)' `
        -ForcePrompt:$ActualizarClaveOpenRouter.IsPresent
    $env:OPENROUTER_API_KEY = $openRouterApiKey
    Push-Location (Join-Path $projectRoot 'backend')
    try {
        & .\mvnw.cmd clean spring-boot:run
        if ($LASTEXITCODE -ne 0) {
            throw 'El backend no pudo iniciar. Si el error indica "password authentication failed", actualiza la clave guardada ejecutando el script con -ActualizarClave.'
        }
    } finally { Pop-Location }
} finally {
    if ($databasePassword) { $databasePassword.Dispose() }
    $groqApiKey = $null
    $geminiApiKey = $null
    $openRouterApiKey = $null
    foreach ($key in $oldValues.Keys) { [Environment]::SetEnvironmentVariable($key, $oldValues[$key], 'Process') }
}
