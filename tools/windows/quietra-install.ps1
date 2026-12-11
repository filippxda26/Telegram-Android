# Windows PowerShell 5.1+, run from an administrator terminal.
# Installs only into C:\ProgramData\Quietra. No machine/user environment changes.
[CmdletBinding()]
param([switch]$SdkOnly)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$Root = 'C:\ProgramData\Quietra'
$Repo = 'filippxda26/Telegram-Android'
$RepoUrl = "https://github.com/$Repo"
$RunnerName = 'quietra-build-pc'
$Runner = Join-Path $Root 'runner'
$Sdk = Join-Path $Root 'android-sdk'
$Jdk = Join-Path $Root 'jdk-21'
$Download = Join-Path $Root 'downloads'
$headers = @{ 'User-Agent' = 'Quietra-Windows-Setup'; Accept = 'application/json' }
$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Open an administrator PowerShell or Command Prompt, then run Quietra.bat.'
}
if ([Environment]::Is64BitOperatingSystem -eq $false -or $env:PROCESSOR_ARCHITECTURE -ne 'AMD64') {
    throw 'This installer requires Windows x64.'
}
function Invoke-Native {
    param([string]$File, [string[]]$Arguments)
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$File exited with code $LASTEXITCODE" }
}
function Get-VerifiedArchive {
    param([string]$Url, [string]$Path, [string]$Hash, [string]$Algorithm = 'SHA256')
    $uri = [Uri]$Url
    if ($uri.Scheme -ne 'https' -or $uri.Host -notin @('github.com','dl.google.com')) {
        throw 'Unexpected archive download host.'
    }
    $pattern = if ($Algorithm -eq 'SHA1') { '^[0-9a-fA-F]{40}$' } else { '^[0-9a-fA-F]{64}$' }
    if ($Hash -notmatch $pattern) { throw 'Official archive checksum is missing or invalid.' }
    if ((Test-Path -LiteralPath $Path) -and ((Get-FileHash -LiteralPath $Path -Algorithm $Algorithm).Hash -eq $Hash)) {
        return
    }
    $partial = "$Path.part"
    try {
        Invoke-WebRequest -UseBasicParsing -Uri $Url -OutFile $partial -Headers @{ 'User-Agent' = 'Quietra-Windows-Setup' }
        if ((Get-FileHash -LiteralPath $partial -Algorithm $Algorithm).Hash -ne $Hash) { throw 'Archive checksum mismatch.' }
        Move-Item -LiteralPath $partial -Destination $Path -Force
    } finally {
        if (Test-Path -LiteralPath $partial) { Remove-Item -LiteralPath $partial -Force }
    }
}
function Expand-VerifiedDirectory {
    param([string]$Archive, [string]$Destination, [switch]$SingleRoot)
    if (Test-Path -LiteralPath $Destination) {
        throw "Directory already exists but is incomplete: $Destination. Inspect it before retrying."
    }
    $stage = Join-Path $Download ('stage-' + [Guid]::NewGuid().ToString('N'))
    try {
        Expand-Archive -LiteralPath $Archive -DestinationPath $stage
        if ($SingleRoot) {
            $entries = @(Get-ChildItem -LiteralPath $stage -Force)
            if ($entries.Count -ne 1 -or -not $entries[0].PSIsContainer) { throw 'Unexpected archive layout.' }
            Move-Item -LiteralPath $entries[0].FullName -Destination $Destination
        } else {
            Move-Item -LiteralPath $stage -Destination $Destination
        }
    } finally {
        if (Test-Path -LiteralPath $stage) { Remove-Item -LiteralPath $stage -Recurse -Force }
    }
}
New-Item -ItemType Directory -Force -Path $Root | Out-Null
if ((Get-Item -LiteralPath $Root).Attributes -band [IO.FileAttributes]::ReparsePoint) {
    throw 'Quietra root must not be a junction or symbolic link.'
}
# Use the default Windows runner service identity. Do not grant Everyone access.
Invoke-Native 'icacls.exe' @($Root, '/inheritance:r', '/grant:r', '*S-1-5-32-544:(OI)(CI)F', '*S-1-5-18:(OI)(CI)F', '*S-1-5-20:(OI)(CI)M')
foreach ($dir in @($Download, $Sdk, (Join-Path $Root 'gradle-cache'), (Join-Path $Root 'build-cache'), (Join-Path $Root 'android-user'), (Join-Path $Root 'rust'), (Join-Path $Root 'logs'))) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}
Write-Host '=== JDK 21 ==='
$java = Join-Path $Jdk 'bin\java.exe'
if (-not (Test-Path -LiteralPath $java -PathType Leaf)) {
    $metadata = @(Invoke-RestMethod -Uri 'https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse' -Headers $headers)
    if ($metadata.Count -eq 0) { throw 'Adoptium did not return a JDK.' }
    $pkg = $metadata[0].binary.package
    $archive = Join-Path $Download $pkg.name
    Get-VerifiedArchive -Url $pkg.link -Path $archive -Hash $pkg.checksum
    Expand-VerifiedDirectory -Archive $archive -Destination $Jdk -SingleRoot
}
$javaVersion = & $java --version
if ($LASTEXITCODE -ne 0 -or ($javaVersion -join ' ') -notmatch '(^|\s)21(\.|[+\s]|$)') { throw 'Expected a working Java 21 JDK.' }
$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = $Sdk
$env:ANDROID_SDK_ROOT = $Sdk
$env:ANDROID_USER_HOME = Join-Path $Root 'android-user'
$env:GRADLE_USER_HOME = Join-Path $Root 'gradle-cache'
$env:Path = "$Jdk\bin;$Sdk\platform-tools;$env:Path"

Write-Host '=== Android SDK / NDK / CMake ==='
$cmdRoot = Join-Path $Sdk 'cmdline-tools'
New-Item -ItemType Directory -Force -Path $cmdRoot | Out-Null
$cmdLatest = Join-Path $cmdRoot 'latest'
$sdkManager = Join-Path $cmdLatest 'bin\sdkmanager.bat'
if (-not (Test-Path -LiteralPath $sdkManager -PathType Leaf)) {
    [xml]$repoXml = (Invoke-WebRequest -UseBasicParsing -Uri 'https://dl.google.com/android/repository/repository2-1.xml').Content
    $packages = @($repoXml.SelectNodes("//*[local-name()='remotePackage' and @path='cmdline-tools;latest']"))
    $windowsArchive = $null
    foreach ($package in $packages) {
        $windowsArchive = $package.SelectSingleNode("./*[local-name()='archives']/*[local-name()='archive'][*[local-name()='host-os']='windows']/*[local-name()='complete']")
        if ($null -ne $windowsArchive) { break }
    }
    if ($null -eq $windowsArchive) { throw 'Official Windows command-line tools archive not found.' }
    $archiveName = $windowsArchive.SelectSingleNode("./*[local-name()='url']").InnerText
    if ($archiveName -notmatch '^commandlinetools-win-[0-9]+_latest\.zip$') { throw 'Unexpected SDK archive name.' }
    $checksum = $windowsArchive.SelectSingleNode("./*[local-name()='checksum']")
    $algorithm = if ($checksum.InnerText.Length -eq 40) { 'SHA1' } else { 'SHA256' }
    $archive = Join-Path $Download $archiveName
    Get-VerifiedArchive -Url "https://dl.google.com/android/repository/$archiveName" -Path $archive -Hash $checksum.InnerText -Algorithm $algorithm
    Expand-VerifiedDirectory -Archive $archive -Destination $cmdLatest -SingleRoot
}
$required = [ordered]@{
    'platform-tools' = 'platform-tools\adb.exe'
    'platforms;android-36' = 'platforms\android-36\android.jar'
    'build-tools;36.0.0' = 'build-tools\36.0.0\apksigner.bat'
    'ndk;27.2.12479018' = 'ndk\27.2.12479018\source.properties'
    'ndk;28.2.13676358' = 'ndk\28.2.13676358\source.properties'
    'cmake;3.22.1' = 'cmake\3.22.1\bin\cmake.exe'
}
$missing = @($required.Keys | Where-Object { -not (Test-Path -LiteralPath (Join-Path $Sdk $required[$_]) -PathType Leaf) })
if ($missing.Count -gt 0) {
    Write-Host 'Review Android SDK licenses and accept them if you agree.'
    Invoke-Native $sdkManager @("--sdk_root=$Sdk", '--licenses')
    Invoke-Native $sdkManager (@("--sdk_root=$Sdk") + $missing)
}
foreach ($key in $required.Keys) {
    if (-not (Test-Path -LiteralPath (Join-Path $Sdk $required[$key]) -PathType Leaf)) { throw "SDK package missing: $key" }
}
if ($SdkOnly) { Write-Host "Quietra SDK ready: $Root"; exit 0 }

Write-Host '=== GitHub Actions runner ==='
if (-not (Get-Command git.exe -ErrorAction SilentlyContinue) -and -not (Test-Path "$env:ProgramFiles\Git\cmd\git.exe")) {
    throw 'Git for Windows is required. Install it system-wide, then run this installer again.'
}
$config = Join-Path $Runner '.runner'
$serviceFile = Join-Path $Runner '.service'
if (Test-Path -LiteralPath $config) {
    $registered = Get-Content -LiteralPath $config -Raw | ConvertFrom-Json
    if ($registered.agentName -ne $RunnerName -or $registered.gitHubUrl.TrimEnd('/') -ne $RepoUrl) {
        throw 'Existing runner belongs to a different registration. Refusing to replace it.'
    }
    if (-not (Test-Path -LiteralPath $serviceFile)) { throw 'Existing Quietra runner has no Windows service. Inspect it before retrying.' }
} else {
    $configCmd = Join-Path $Runner 'config.cmd'
    if (-not (Test-Path -LiteralPath $configCmd)) {
        $release = Invoke-RestMethod -Uri 'https://api.github.com/repos/actions/runner/releases/latest' -Headers $headers
        $asset = @($release.assets | Where-Object { $_.name -match '^actions-runner-win-x64-[0-9.]+\.zip$' })
        if ($asset.Count -ne 1 -or $asset[0].digest -notmatch '^sha256:([a-fA-F0-9]{64})$') {
            throw 'Official runner archive or SHA256 digest unavailable.'
        }
        $runnerHash = $Matches[1]
        $archive = Join-Path $Download $asset[0].name
        Get-VerifiedArchive -Url $asset[0].browser_download_url -Path $archive -Hash $runnerHash
        Expand-VerifiedDirectory -Archive $archive -Destination $Runner
    }
    $token = $null
    $gh = Get-Command gh.exe -ErrorAction SilentlyContinue
    if ($gh) {
        # Windows PowerShell may treat native stderr as an error record.
        # Always permit the interactive-token fallback after a CLI failure.
        $previousErrorActionPreference = $ErrorActionPreference
        try {
            $ErrorActionPreference = 'Continue'
            & $gh.Source auth status 2>$null
            if ($LASTEXITCODE -eq 0) {
                $token = & $gh.Source api --method POST "/repos/$Repo/actions/runners/registration-token" --jq .token
                if ($LASTEXITCODE -ne 0) { $token = $null }
            }
        } finally {
            $ErrorActionPreference = $previousErrorActionPreference
        }
    }
    if (-not $token) {
        Write-Host "Get a registration token from $RepoUrl/settings/actions/runners/new"
        $secret = Read-Host 'Runner registration token' -AsSecureString
        $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
        try { $token = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
    }
    if ([string]::IsNullOrWhiteSpace($token)) { throw 'Runner registration token is required.' }
    Push-Location $Runner
    try {
        # No --replace: do not overwrite any existing remote runner.
        & .\config.cmd --url $RepoUrl --token $token --name $RunnerName --labels $RunnerName --work '_work' --unattended --runasservice --windowslogonaccount 'NT AUTHORITY\NETWORK SERVICE'
        if ($LASTEXITCODE -ne 0) { throw "Runner registration failed ($LASTEXITCODE)." }
    } finally {
        $token = $null
        Pop-Location
    }
}
$service = (Get-Content -LiteralPath $serviceFile -Raw).Trim()
if ($service -notlike 'actions.runner.*') { throw 'Unexpected Windows service name.' }
if ((Get-Service -Name $service).Status -ne 'Running') { Start-Service -Name $service }
Get-Service -Name $service | Format-Table Status, Name
Write-Host "Quietra runner ready: $RunnerName"
Write-Host "Check online status: $RepoUrl/settings/actions/runners"
