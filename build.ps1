<#
.SYNOPSIS
    ClassUp one-click build script for Windows.

.DESCRIPTION
    Checks Node.js, JDK 21 and Android SDK, installs npm dependencies when needed,
    builds the web app, syncs Capacitor Android and builds an APK.

    Default: build debug APK.

.PARAMETER Release
    Build the unsigned release APK instead of debug.

.PARAMETER WebOnly
    Only build the web app into dist/ (skip Android).

.PARAMETER Install
    Install the debug APK to a connected device/emulator and launch the app.

.PARAMETER Device
    Optional adb serial used with -Install when multiple devices are connected.

.PARAMETER Clean
    Run Gradle clean before assembling the APK.

.PARAMETER SkipDeps
    Do not run npm install even when node_modules looks stale.

.PARAMETER SyncVscode
    Export Android SDK/AAR/R.jar compile dependencies into android/.vscode-libs/
    for VS Code Java IntelliSense (redhat.java) without touching Android Studio.

.PARAMETER Setup
    One-click VS Code + development environment bootstrap:
    checks/auto-installs Node.js LTS, JDK 21, Android SDK (Platform/Build-Tools/Platform-Tools),
    VS Code recommended extensions (redhat.java, Vue.volar), npm dependencies, and
    android/.vscode-libs/ for full Ctrl+Click Java navigation without disturbing Android Studio.

.PARAMETER SkipExtensions
    Used with -Setup to skip installing VS Code extensions via the "code" CLI.

.EXAMPLE
    .\build.ps1

.EXAMPLE
    .\build.ps1 -Install

.EXAMPLE
    .\build.ps1 -Release

.EXAMPLE
    .\build.ps1 -SyncVscode

.EXAMPLE
    .\build.ps1 -Setup
#>
[CmdletBinding()]
param(
    [switch]$Release,
    [switch]$WebOnly,
    [switch]$Install,
    [string]$Device = '',
    [switch]$Clean,
    [switch]$SkipDeps,
    [switch]$SyncVscode,
    [switch]$Setup,
    [switch]$SkipExtensions
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = $PSScriptRoot
Set-Location -LiteralPath $ProjectRoot

if ($Release -and $Install) {
    Write-Host 'ERROR: -Install only supports debug builds. Sign the release APK and install it manually.' -ForegroundColor Red
    exit 1
}
if ($WebOnly -and $Install) {
    Write-Host 'ERROR: -Install cannot be used with -WebOnly.' -ForegroundColor Red
    exit 1
}
if ($SyncVscode -and ($Release -or $WebOnly -or $Install -or $Setup)) {
    Write-Host 'ERROR: -SyncVscode cannot be combined with -Release, -WebOnly, -Install, or -Setup.' -ForegroundColor Red
    exit 1
}
if ($Setup -and ($Release -or $WebOnly -or $Install)) {
    Write-Host 'ERROR: -Setup cannot be combined with -Release, -WebOnly, or -Install.' -ForegroundColor Red
    exit 1
}

$script:Step = 0
if ($Setup) { $script:TotalSteps = 4 }
elseif ($SyncVscode) { $script:TotalSteps = 2 }
elseif ($WebOnly) { $script:TotalSteps = 2 }
elseif ($Install) { $script:TotalSteps = 6 }
else { $script:TotalSteps = 5 }
$script:StartedAt = Get-Date
$script:ApkPath = $null

function Write-Step {
    param([string]$Message)
    $script:Step++
    Write-Host ''
    Write-Host ('[{0}/{1}] {2}' -f $script:Step, $script:TotalSteps, $Message) -ForegroundColor Cyan
}

function Fail {
    param([string]$Message)
    Write-Host ''
    Write-Host ('ERROR: ' + $Message) -ForegroundColor Red
    exit 1
}

function Invoke-Tool {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [string[]]$Arguments = @()
    )
    & $FilePath @Arguments
    if ($LASTEXITCODE -ne 0) {
        Fail ('Command failed with exit code {0}: {1} {2}' -f $LASTEXITCODE, $FilePath, ($Arguments -join ' '))
    }
}

function Get-CommandPath {
    param([string]$Name)
    $cmd = Get-Command $Name -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return $null
}

function Sync-ProcessPath {
    $parts = New-Object System.Collections.Generic.List[string]
    foreach ($raw in @(
        $env:Path,
        [Environment]::GetEnvironmentVariable('Path', 'Machine'),
        [Environment]::GetEnvironmentVariable('Path', 'User')
    )) {
        if ([string]::IsNullOrWhiteSpace($raw)) { continue }
        foreach ($entry in ($raw -split ';')) {
            $trimmed = $entry.Trim()
            if ($trimmed -and -not $parts.Contains($trimmed)) {
                $parts.Add($trimmed)
            }
        }
    }
    foreach ($common in @(
        (Join-Path $env:ProgramFiles 'nodejs'),
        (Join-Path $env:LOCALAPPDATA 'Programs\Microsoft VS Code\bin'),
        (Join-Path $env:ProgramFiles 'Microsoft VS Code\bin')
    )) {
        if ($common -and (Test-Path -LiteralPath $common) -and -not $parts.Contains($common)) {
            $parts.Add($common)
        }
    }
    $env:Path = $parts -join ';'
}

function Get-WindowsHttpProxy {
    try {
        $reg = Get-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -ErrorAction Stop
        if ($reg.ProxyEnable -ne 1 -or [string]::IsNullOrWhiteSpace($reg.ProxyServer)) { return $null }
        $server = $reg.ProxyServer.Trim()
        if ($server -match '=') {
            $picked = $null
            foreach ($pair in ($server -split ';')) {
                if ($pair -match '^\s*https=(.+)$') { $picked = $Matches[1].Trim(); break }
                if ($pair -match '^\s*http=(.+)$' -and -not $picked) { $picked = $Matches[1].Trim() }
            }
            if (-not $picked) { return $null }
            $server = $picked
        }
        $server = $server -replace '^https?://', ''
        if ($server -match '^([A-Za-z0-9.\-]+):(\d+)$') {
            return [pscustomobject]@{
                Host = $Matches[1].Trim()
                Port = [int]$Matches[2]
            }
        }
    } catch {
        return $null
    }
    return $null
}

function Get-GradleUrlHash {
    param([Parameter(Mandatory = $true)][string]$DistributionUrl)
    Add-Type -AssemblyName System.Numerics -ErrorAction SilentlyContinue
    $md5 = [System.Security.Cryptography.MD5]::Create()
    try {
        $bytes = $md5.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($DistributionUrl))
    } finally {
        $md5.Dispose()
    }
    $littleEndian = New-Object byte[] ($bytes.Length + 1)
    for ($i = 0; $i -lt $bytes.Length; $i++) {
        $littleEndian[$i] = $bytes[$bytes.Length - 1 - $i]
    }
    $littleEndian[$bytes.Length] = 0
    $value = New-Object System.Numerics.BigInteger (,$littleEndian)
    if ($value.IsZero) { return '0' }
    $alphabet = '0123456789abcdefghijklmnopqrstuvwxyz'
    $chars = New-Object System.Collections.Generic.List[char]
    $base = [System.Numerics.BigInteger]::new(36)
    $rem = [System.Numerics.BigInteger]::Zero
    while (-not $value.IsZero) {
        $value = [System.Numerics.BigInteger]::DivRem($value, $base, [ref]$rem)
        $chars.Add($alphabet[[int]$rem])
    }
    $chars.Reverse()
    return (-join $chars)
}

function Ensure-GradleDistributionCached {
    $propsPath = Join-Path $ProjectRoot 'android\gradle\wrapper\gradle-wrapper.properties'
    if (-not (Test-Path -LiteralPath $propsPath)) { return }
    $line = Get-Content -LiteralPath $propsPath -ErrorAction SilentlyContinue |
        Where-Object { $_ -match '^\s*distributionUrl\s*=' } |
        Select-Object -First 1
    if (-not $line) { return }
    $url = ($line -replace '^\s*distributionUrl\s*=\s*', '').Trim()
    $url = $url -replace '\\:', ':' -replace '\\\\', '\'
    if ($url -notmatch '^https://services\.gradle\.org/distributions/(gradle-[0-9A-Za-z.\-]+-(?:bin|all))\.zip$') {
        return
    }
    $baseName = $Matches[1]
    $zipName = $baseName + '.zip'
    $hash = Get-GradleUrlHash -DistributionUrl $url
    $gradleUserHome = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $env:USERPROFILE '.gradle' }
    $distDir = Join-Path $gradleUserHome ("wrapper\dists\$baseName\$hash")
    $okFile = Join-Path $distDir ($zipName + '.ok')
    if (Test-Path -LiteralPath $okFile) {
        return
    }

    Write-Host ('Gradle distribution not cached yet (' + $zipName + '); checking fast mirror with official SHA-256 verification...') -ForegroundColor DarkGray
    $curl = Get-CommandPath 'curl.exe'
    $expectedSha = $null
    try {
        if ($curl) {
            $shaRaw = (& $curl -fsSL --max-time 15 --noproxy '*' ($url + '.sha256') 2>$null | Out-String).Trim()
        } else {
            [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
            $shaRaw = (Invoke-RestMethod -Uri ($url + '.sha256') -TimeoutSec 15 | Out-String).Trim()
        }
        if ($shaRaw -match '^[0-9a-fA-F]{64}$') { $expectedSha = $shaRaw.ToLowerInvariant() }
    } catch {
        $expectedSha = $null
    }
    if (-not $expectedSha) {
        Write-Host 'Could not fetch official Gradle SHA-256; falling back to default gradlew download.' -ForegroundColor DarkGray
        return
    }

    $mirrorUrl = 'https://mirrors.cloud.tencent.com/gradle/' + $zipName
    $tmpRoot = Join-Path ([System.IO.Path]::GetTempPath()) ('classup-gradle-' + [guid]::NewGuid().ToString('N'))
    $tmpZip = Join-Path $tmpRoot $zipName
    $tmpExtract = Join-Path $tmpRoot 'extract'
    New-Item -ItemType Directory -Path $tmpExtract -Force | Out-Null
    try {
        Write-Host ('Downloading ' + $zipName + ' from Tencent Cloud mirror...') -ForegroundColor Yellow
        $downloaded = $false
        if ($curl) {
            & $curl -fL --noproxy '*' --connect-timeout 15 --progress-bar -o $tmpZip $mirrorUrl
            if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmpZip)) { $downloaded = $true }
        } else {
            [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
            Invoke-WebRequest -Uri $mirrorUrl -OutFile $tmpZip -UseBasicParsing -TimeoutSec 300
            if (Test-Path -LiteralPath $tmpZip) { $downloaded = $true }
        }
        if (-not $downloaded) {
            Write-Host 'Mirror download unavailable; falling back to default gradlew download.' -ForegroundColor DarkGray
            return
        }
        $actualSha = (Get-FileHash -LiteralPath $tmpZip -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($actualSha -ne $expectedSha) {
            Write-Host ('WARNING: Mirror SHA-256 mismatch (' + $actualSha + ' != ' + $expectedSha + '); ignoring mirror and falling back to official Gradle URL.') -ForegroundColor Yellow
            return
        }
        Write-Host 'Official SHA-256 verified! Extracting Gradle distribution into wrapper cache...' -ForegroundColor DarkGray
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        [System.IO.Compression.ZipFile]::ExtractToDirectory($tmpZip, $tmpExtract)
        $extractedGradle = Get-ChildItem -LiteralPath $tmpExtract -Directory -Filter 'gradle-*' | Select-Object -First 1
        if (-not $extractedGradle -or -not (Test-Path -LiteralPath (Join-Path $extractedGradle.FullName 'bin\gradle.bat'))) {
            Write-Host 'WARNING: Unexpected Gradle archive layout; falling back to default gradlew download.' -ForegroundColor Yellow
            return
        }
        New-Item -ItemType Directory -Path $distDir -Force | Out-Null
        Get-ChildItem -LiteralPath $distDir -Force -ErrorAction SilentlyContinue | ForEach-Object {
            Remove-Item -LiteralPath $_.FullName -Recurse -Force -ErrorAction SilentlyContinue
        }
        Move-Item -LiteralPath $extractedGradle.FullName -Destination (Join-Path $distDir $extractedGradle.Name)
        [System.IO.File]::WriteAllBytes((Join-Path $distDir ($zipName + '.lck')), [byte[]]@())
        [System.IO.File]::WriteAllBytes($okFile, [byte[]]@())
        Write-Host ('Cached ' + $baseName + ' successfully (official SHA-256 verified).') -ForegroundColor Green
    } catch {
        Write-Host ('Mirror pre-cache skipped (' + $_.Exception.Message + '); falling back to default gradlew download.') -ForegroundColor DarkGray
    } finally {
        Remove-Item -LiteralPath $tmpRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}

function Get-CompileSdkVersion {
    $varsFile = Join-Path $ProjectRoot 'android\variables.gradle'
    if (Test-Path -LiteralPath $varsFile) {
        $match = Select-String -LiteralPath $varsFile -Pattern 'compileSdkVersion\s*=\s*(\d+)' | Select-Object -First 1
        if ($match) { return [int]$match.Matches[0].Groups[1].Value }
    }
    return 37
}

function Install-WingetPackage {
    param(
        [Parameter(Mandatory = $true)][string]$PackageId,
        [Parameter(Mandatory = $true)][string]$DisplayName
    )
    $winget = Get-CommandPath 'winget'
    if (-not $winget) {
        Fail ($DisplayName + ' is missing and winget is not available. Please install ' + $DisplayName + ' manually and re-run.')
    }
    Write-Host ('Installing ' + $DisplayName + ' via winget (' + $PackageId + ')...') -ForegroundColor Yellow
    Invoke-Tool -FilePath $winget -Arguments @(
        'install',
        '--id', $PackageId,
        '--exact',
        '--accept-source-agreements',
        '--accept-package-agreements',
        '--disable-interactivity'
    )
    Sync-ProcessPath
}

function Ensure-Node {
    param([switch]$AutoInstall)
    $hasNode = [bool](Get-CommandPath 'node')
    $parts = if ($hasNode) { Get-NodeVersionParts } else { $null }
    $supported = $false
    if ($parts) {
        $major = $parts[0]
        $minor = $parts[1]
        $supported = ($major -eq 20 -and $minor -ge 19) -or ($major -ge 22 -and ($major -gt 22 -or $minor -ge 12))
    }
    if (-not $hasNode -or -not $supported) {
        if ($AutoInstall) {
            Install-WingetPackage -PackageId 'OpenJS.NodeJS.LTS' -DisplayName 'Node.js LTS'
        }
    }
    Resolve-Node
}

function Repair-BrokenGradleLocalJavaHome {
    param([Parameter(Mandatory = $true)][string]$ValidJdk)
    $cfgPath = Join-Path $ProjectRoot 'android\.gradle\config.properties'
    if (-not (Test-Path -LiteralPath $cfgPath)) { return }
    try {
        $raw = [System.IO.File]::ReadAllText($cfgPath, [System.Text.Encoding]::UTF8)
        if ($raw -match 'redhat\.java') {
            $escaped = ($ValidJdk -replace '\\', '\\') -replace ':', '\:'
            $fixed = [regex]::Replace($raw, '(?m)^\s*java\.home\s*=.*$', ('java.home=' + $escaped))
            [System.IO.File]::WriteAllText($cfgPath, $fixed, (New-Object System.Text.UTF8Encoding($false)))
            Write-Host ('Repaired android\.gradle\config.properties java.home (was pointing at VS Code redhat.java JRE).') -ForegroundColor Yellow
        }
    } catch {
        Write-Host ('WARNING: Could not inspect android\.gradle\config.properties: ' + $_.Exception.Message) -ForegroundColor Yellow
    }
}

function Ensure-LocalPropertiesSdk {
    param([Parameter(Mandatory = $true)][string]$SdkPath)
    $localProps = Join-Path $ProjectRoot 'android\local.properties'
    $needsWrite = $true
    if (Test-Path -LiteralPath $localProps) {
        $line = Get-Content -LiteralPath $localProps -ErrorAction SilentlyContinue |
            Where-Object { $_ -match '^\s*sdk\.dir\s*=' } |
            Select-Object -First 1
        if ($line) {
            $existing = ($line -replace '^\s*sdk\.dir\s*=\s*', '').Trim()
            $existing = $existing -replace '\\\\', '\' -replace '\\:', ':'
            if ($existing -and (Test-Path -LiteralPath $existing)) {
                $needsWrite = $false
            }
        }
    }
    if ($needsWrite) {
        $escaped = ($SdkPath -replace '\\', '\\') -replace ':', '\:'
        $content = "# Auto-generated by build.ps1 (gitignored)`r`nsdk.dir=$escaped`r`n"
        [System.IO.File]::WriteAllText($localProps, $content, (New-Object System.Text.UTF8Encoding($false)))
        Write-Host ('Wrote android\local.properties -> ' + $SdkPath) -ForegroundColor DarkGray
    }
}

function Get-AndroidRepoManifest {
    try {
        [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
        return Invoke-RestMethod -Uri 'https://dl.google.com/android/repository/repository2-3.xml' -TimeoutSec 25
    } catch {
        return $null
    }
}

function Ensure-AndroidSdkPackages {
    param(
        [Parameter(Mandatory = $true)][string]$SdkPath,
        [Parameter(Mandatory = $true)][int]$CompileSdk
    )
    $hasPlatformTools = Test-Path -LiteralPath (Join-Path $SdkPath 'platform-tools\adb.exe')
    $hasPlatform = [bool](Get-ChildItem -LiteralPath (Join-Path $SdkPath 'platforms') -Directory -Filter ("android-" + $CompileSdk + '*') -ErrorAction SilentlyContinue | Select-Object -First 1)
    $hasBuildTools = [bool](Get-ChildItem -LiteralPath (Join-Path $SdkPath 'build-tools') -Directory -Filter ($CompileSdk.ToString() + '.*') -ErrorAction SilentlyContinue | Select-Object -First 1)

    if ($hasPlatformTools -and $hasPlatform -and $hasBuildTools) {
        return
    }

    New-Item -ItemType Directory -Path $SdkPath -Force | Out-Null
    $sdkManager = Join-Path $SdkPath 'cmdline-tools\latest\bin\sdkmanager.bat'
    $manifest = Get-AndroidRepoManifest

    if (-not (Test-Path -LiteralPath $sdkManager)) {
        Write-Host 'Downloading official Android SDK Command-Line Tools...' -ForegroundColor Yellow
        $downloadUrl = 'https://dl.google.com/android/repository/commandlinetools-win-17093898_latest.zip'
        if ($manifest) {
            $pkg = @($manifest.'sdk-repository'.remotePackage | Where-Object { $_.path -eq 'cmdline-tools;latest' })
            $winArchive = $pkg | ForEach-Object { $_.archives.archive } | Where-Object { $_.'host-os' -eq 'windows' } | Select-Object -First 1
            if ($winArchive -and $winArchive.complete.url) {
                $downloadUrl = 'https://dl.google.com/android/repository/' + $winArchive.complete.url
            }
        }
        $tmpRoot = Join-Path ([System.IO.Path]::GetTempPath()) ('classup-cmdline-tools-' + [guid]::NewGuid().ToString('N'))
        $zipPath = Join-Path $tmpRoot 'cmdline-tools.zip'
        $extractDir = Join-Path $tmpRoot 'extract'
        New-Item -ItemType Directory -Path $extractDir -Force | Out-Null
        try {
            [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
            Invoke-WebRequest -Uri $downloadUrl -OutFile $zipPath -UseBasicParsing -TimeoutSec 180
            Expand-Archive -Path $zipPath -DestinationPath $extractDir -Force
            $sourceTools = Join-Path $extractDir 'cmdline-tools'
            if (-not (Test-Path -LiteralPath (Join-Path $sourceTools 'bin\sdkmanager.bat'))) {
                Fail 'Downloaded Android commandlinetools archive did not contain cmdline-tools\bin\sdkmanager.bat.'
            }
            $cmdlineParent = Join-Path $SdkPath 'cmdline-tools'
            $latestDir = Join-Path $cmdlineParent 'latest'
            New-Item -ItemType Directory -Path $cmdlineParent -Force | Out-Null
            if (Test-Path -LiteralPath $latestDir) { Remove-Item -LiteralPath $latestDir -Recurse -Force }
            Move-Item -LiteralPath $sourceTools -Destination $latestDir
        } finally {
            Remove-Item -LiteralPath $tmpRoot -Recurse -Force -ErrorAction SilentlyContinue
        }
    }

    $platformPkg = if ($CompileSdk -ge 37) { "platforms;android-$CompileSdk.0" } else { "platforms;android-$CompileSdk" }
    $buildToolsPkg = "build-tools;$CompileSdk.0.0"
    if ($manifest) {
        $allPaths = @($manifest.'sdk-repository'.remotePackage.path)
        $exactPlatform = @($allPaths | Where-Object { $_ -eq "platforms;android-$CompileSdk" -or $_ -eq "platforms;android-$CompileSdk.0" } | Sort-Object | Select-Object -First 1)
        if ($exactPlatform) { $platformPkg = $exactPlatform[0] }
        else {
            $fallbackPlatform = @($allPaths | Where-Object { $_ -match "^platforms;android-$CompileSdk(\.\d+)?$" } | Sort-Object | Select-Object -First 1)
            if ($fallbackPlatform) { $platformPkg = $fallbackPlatform[0] }
        }
        $exactBuildTools = @($allPaths | Where-Object { $_ -eq "build-tools;$CompileSdk.0.0" } | Select-Object -First 1)
        if ($exactBuildTools) { $buildToolsPkg = $exactBuildTools[0] }
        else {
            $fallbackBuildTools = @($allPaths | Where-Object { $_ -match "^build-tools;$CompileSdk\.\d+\.\d+$" } | Sort-Object -Descending | Select-Object -First 1)
            if ($fallbackBuildTools) { $buildToolsPkg = $fallbackBuildTools[0] }
        }
    }

    $toInstall = New-Object System.Collections.Generic.List[string]
    if (-not $hasPlatformTools) { $toInstall.Add('platform-tools') }
    if (-not $hasPlatform) { $toInstall.Add($platformPkg) }
    if (-not $hasBuildTools) { $toInstall.Add($buildToolsPkg) }

    $proxyArgs = @()
    $proxy = Get-WindowsHttpProxy
    $installViaSdkManager = {
        param([string[]]$ExtraArgs)
        $oldEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            (1..30 | ForEach-Object { 'y' }) | & $sdkManager ("--sdk_root=" + $SdkPath) @ExtraArgs --licenses | Out-Null
            $argsList = @("--sdk_root=$SdkPath") + $ExtraArgs + @($toInstall.ToArray())
            & $sdkManager @argsList
            return $LASTEXITCODE
        } finally {
            $ErrorActionPreference = $oldEap
        }
    }

    Write-Host ('Accepting Android SDK licenses and installing: ' + ($toInstall -join ', ')) -ForegroundColor Yellow
    $sdkExit = & $installViaSdkManager @()
    if ($sdkExit -ne 0 -and $proxy) {
        Write-Host ('Direct sdkmanager failed; retrying with Windows system HTTP proxy (' + $proxy.Host + ':' + $proxy.Port + ')...') -ForegroundColor Yellow
        $proxyArgs = @('--proxy=http', ('--proxy_host=' + $proxy.Host), ('--proxy_port=' + $proxy.Port))
        $sdkExit = & $installViaSdkManager $proxyArgs
    }
    if ($sdkExit -ne 0) {
        Fail ('sdkmanager failed with exit code ' + $sdkExit + ' while installing: ' + ($toInstall -join ', '))
    }
}

function Resolve-VscodeCli {
    $cmd = Get-CommandPath 'code.cmd'
    if ($cmd) { return $cmd }
    $cmd = Get-CommandPath 'code'
    if ($cmd) { return $cmd }
    foreach ($candidate in @(
        (Join-Path $env:LOCALAPPDATA 'Programs\Microsoft VS Code\bin\code.cmd'),
        (Join-Path $env:ProgramFiles 'Microsoft VS Code\bin\code.cmd')
    )) {
        if ($candidate -and (Test-Path -LiteralPath $candidate)) { return $candidate }
    }
    return $null
}

function Ensure-VscodeExtensions {
    if ($SkipExtensions) {
        Write-Host 'Skipping VS Code extension check (-SkipExtensions).' -ForegroundColor DarkGray
        return
    }
    $codeCli = Resolve-VscodeCli
    if (-not $codeCli) {
        Write-Host 'WARNING: VS Code "code" CLI not found on PATH. Open ClassUp in VS Code and accept the recommended extensions (redhat.java, Vue.volar).' -ForegroundColor Yellow
        return
    }
    $installed = @()
    try {
        $installed = @(& $codeCli --list-extensions 2>$null | ForEach-Object { $_.Trim().ToLowerInvariant() } | Where-Object { $_ })
    } catch {
        $installed = @()
    }
    foreach ($ext in @('redhat.java', 'Vue.volar')) {
        if ($installed -contains $ext.ToLowerInvariant()) {
            Write-Host ('VS Code extension installed: ' + $ext) -ForegroundColor DarkGray
        } else {
            Write-Host ('Installing VS Code extension: ' + $ext + '...') -ForegroundColor Yellow
            Invoke-Tool -FilePath $codeCli -Arguments @('--install-extension', $ext)
        }
    }
    if ($installed -contains 'oracle.oracle-java') {
        Write-Host 'WARNING: "oracle.oracle-java" is installed and can conflict with "redhat.java". Disable "oracle.oracle-java" for this workspace in VS Code Extensions.' -ForegroundColor Yellow
    }
}

function Verify-VscodeJavaLibs {
    $libsDir = Join-Path $ProjectRoot 'android\.vscode-libs'
    $required = @(
        '000-sdk-android.jar',
        '001-app-R.jar',
        'capacitor-android.jar',
        'sources\capacitor-android-sources.jar'
    )
    foreach ($rel in $required) {
        $full = Join-Path $libsDir $rel
        if (-not (Test-Path -LiteralPath $full)) {
            Fail ('VS Code Java IntelliSense sync finished, but expected file is missing: ' + $full)
        }
    }
    $jarCount = @(Get-ChildItem -LiteralPath $libsDir -File -Filter '*.jar' -ErrorAction SilentlyContinue).Count
    Write-Host ('Verified VS Code Java libs: ' + $jarCount + ' JARs + Capacitor Java sources in android\.vscode-libs') -ForegroundColor Green
}

function Get-NodeVersionParts {
    try {
        $raw = (& node -v 2>$null | Out-String).Trim()
    } catch {
        return $null
    }
    if ($raw -notmatch '^v(\d+)\.(\d+)') { return $null }
    return @([int]$Matches[1], [int]$Matches[2])
}

function Resolve-Node {
    if (-not (Get-CommandPath 'node')) {
        Fail 'Node.js not found. Install Node.js 22 LTS (need ^20.19.0 or >=22.12.0): https://nodejs.org/'
    }
    $parts = Get-NodeVersionParts
    if (-not $parts) {
        Fail 'Cannot read Node.js version. Run "node -v" to check the installation.'
    }
    $major = $parts[0]
    $minor = $parts[1]
    $supported = ($major -eq 20 -and $minor -ge 19) -or ($major -ge 22 -and ($major -gt 22 -or $minor -ge 12))
    if (-not $supported) {
        Fail ('Node.js v{0}.{1} is too old for Vite 8. Need ^20.19.0 or >=22.12.0; Node.js 24 LTS is recommended for Capacitor 9.' -f $major, $minor)
    }
    if ($major -lt 24) {
        Write-Host ('WARNING: Node.js v{0}.{1} detected; @capacitor/cli 9 recommends Node.js >=24.' -f $major, $minor) -ForegroundColor Yellow
    }
    Write-Host ('Node.js: ' + (& node -v)) -ForegroundColor DarkGray
}

function Get-JavaMajor {
    param([string]$JdkPath)
    if ([string]::IsNullOrWhiteSpace($JdkPath)) { return $null }
    $java = Join-Path $JdkPath 'bin\java.exe'
    if (-not (Test-Path -LiteralPath $java)) { return $null }
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = (& $java -version 2>&1 | Out-String)
    } catch {
        return $null
    } finally {
        $ErrorActionPreference = $oldEap
    }
    if ($output -match 'version "(\d+)') { return [int]$Matches[1] }
    return $null
}

function Resolve-Jdk21 {
    $candidates = New-Object System.Collections.Generic.List[string]
    if ($env:JAVA_HOME) { $candidates.Add($env:JAVA_HOME) }
    $jdksRoot = Join-Path $env:USERPROFILE '.jdks'
    if (Test-Path -LiteralPath $jdksRoot) {
        Get-ChildItem -LiteralPath $jdksRoot -Directory -ErrorAction SilentlyContinue |
            ForEach-Object { $candidates.Add($_.FullName) }
    }
    if ($env:ProgramFiles) {
        $candidates.Add((Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'))
    }
    if (${env:ProgramFiles(x86)}) {
        $candidates.Add((Join-Path ${env:ProgramFiles(x86)} 'Android\Android Studio\jbr'))
    }
    if ($env:LOCALAPPDATA) {
        $candidates.Add((Join-Path $env:LOCALAPPDATA 'Programs\Android Studio\jbr'))
    }
    foreach ($root in @('Java', 'Eclipse Adoptium', 'Microsoft')) {
        if (-not $env:ProgramFiles) { continue }
        $dir = Join-Path $env:ProgramFiles $root
        if (Test-Path -LiteralPath $dir) {
            Get-ChildItem -LiteralPath $dir -Directory -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -match '(jdk|21|22|24)' } |
                ForEach-Object { $candidates.Add($_.FullName) }
        }
    }
    $pathJava = Get-CommandPath 'java'
    if ($pathJava) {
        $candidates.Add((Split-Path -Parent (Split-Path -Parent $pathJava)))
    }
    $unique = @($candidates | Select-Object -Unique)
    foreach ($candidate in $unique) {
        if ((Get-JavaMajor $candidate) -eq 21) { return $candidate }
    }
    foreach ($candidate in $unique) {
        $major = Get-JavaMajor $candidate
        if ($major -and $major -ge 21 -and $major -le 24) { return $candidate }
    }
    return $null
}

function Resolve-AndroidSdk {
    $candidates = New-Object System.Collections.Generic.List[string]
    if ($env:ANDROID_HOME) { $candidates.Add($env:ANDROID_HOME) }
    if ($env:ANDROID_SDK_ROOT) { $candidates.Add($env:ANDROID_SDK_ROOT) }
    if ($env:LOCALAPPDATA) { $candidates.Add((Join-Path $env:LOCALAPPDATA 'Android\Sdk')) }
    $localProperties = Join-Path $ProjectRoot 'android\local.properties'
    if (Test-Path -LiteralPath $localProperties) {
        $line = Get-Content -LiteralPath $localProperties -ErrorAction SilentlyContinue |
            Where-Object { $_ -match '^\s*sdk\.dir\s*=' } |
            Select-Object -First 1
        if ($line) {
            $value = ($line -replace '^\s*sdk\.dir\s*=\s*', '').Trim()
            $value = $value -replace '\\\\', '\' -replace '\\:', ':'
            $candidates.Add($value)
        }
    }
    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if (-not $candidate) { continue }
        if ((Test-Path -LiteralPath $candidate) -and
            ((Test-Path -LiteralPath (Join-Path $candidate 'platforms')) -or
             (Test-Path -LiteralPath (Join-Path $candidate 'platform-tools')))) {
            return $candidate
        }
    }
    return $null
}

function Test-NeedsNpmInstall {
    $nodeModules = Join-Path $ProjectRoot 'node_modules'
    if (-not (Test-Path -LiteralPath $nodeModules)) { return $true }
    $stampPath = Join-Path $nodeModules '.package-lock.json'
    if (-not (Test-Path -LiteralPath $stampPath)) { return $true }
    $stampTime = (Get-Item -LiteralPath $stampPath).LastWriteTimeUtc
    foreach ($name in @('package.json', 'package-lock.json')) {
        $file = Join-Path $ProjectRoot $name
        if ((Test-Path -LiteralPath $file) -and
            ((Get-Item -LiteralPath $file).LastWriteTimeUtc -gt $stampTime)) {
            return $true
        }
    }
    try {
        $pkg = Get-Content -LiteralPath (Join-Path $ProjectRoot 'package.json') -Raw | ConvertFrom-Json
        $groups = @($pkg.dependencies, $pkg.devDependencies)
        foreach ($group in $groups) {
            if ($null -eq $group) { continue }
            foreach ($property in $group.PSObject.Properties) {
                $depPath = Join-Path $nodeModules (($property.Name -replace '/', '\') + '\package.json')
                if (-not (Test-Path -LiteralPath $depPath)) { return $true }
            }
        }
    } catch {
        return $true
    }
    return $false
}

function Get-AppId {
    $appId = 'com.classup.app'
    $configFile = Join-Path $ProjectRoot 'capacitor.config.ts'
    if (Test-Path -LiteralPath $configFile) {
        $match = Select-String -LiteralPath $configFile -Pattern "appId:\s*'([^']+)'" | Select-Object -First 1
        if ($match) { $appId = $match.Matches[0].Groups[1].Value }
    }
    return $appId
}

Write-Host ''
if ($Setup) {
    Write-Host 'ClassUp one-click VS Code & environment setup' -ForegroundColor Green
} else {
    Write-Host 'ClassUp one-click build' -ForegroundColor Green
}
Write-Host ('Project: ' + $ProjectRoot)

# ---------------------------------------------------------------------------
# 1. Environment + dependencies
# ---------------------------------------------------------------------------
Write-Step 'Checking environment and dependencies'
Ensure-Node -AutoInstall:$Setup

$npmCmd = Get-CommandPath 'npm.cmd'
if (-not $npmCmd) { $npmCmd = Get-CommandPath 'npm' }
if (-not $npmCmd) { Fail 'npm not found. Reinstall Node.js LTS and reopen the terminal.' }

$gradleJavaHomeArg = $null
if (-not $WebOnly) {
    $jdk = Resolve-Jdk21
    if (-not $jdk -and $Setup) {
        Install-WingetPackage -PackageId 'Microsoft.OpenJDK.21' -DisplayName 'Microsoft OpenJDK 21'
        $jdk = Resolve-Jdk21
    }
    if (-not $jdk) {
        Fail 'JDK 21 not found. Run ".\build.ps1 -Setup" (or install JDK 21 and set JAVA_HOME).'
    }
    $jdkMajor = Get-JavaMajor $jdk
    $env:JAVA_HOME = $jdk
    $env:Path = (Join-Path $jdk 'bin') + ';' + $env:Path
    $gradleJavaHomeArg = '-Dorg.gradle.java.home=' + ($jdk -replace '\\', '/')
    Write-Host ('JDK: ' + $jdk + ' (' + $jdkMajor + ')') -ForegroundColor DarkGray
    Repair-BrokenGradleLocalJavaHome -ValidJdk $jdk

    $compileSdk = Get-CompileSdkVersion
    $sdk = Resolve-AndroidSdk
    if (-not $sdk -and $Setup) {
        if (-not $env:LOCALAPPDATA) { Fail 'LOCALAPPDATA is not set; cannot choose default Android SDK directory.' }
        $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
    }
    if (-not $sdk) {
        Fail ('Android SDK not found. Run ".\build.ps1 -Setup" or install Android Studio/SDK (Platform ' + $compileSdk + ') and set ANDROID_HOME.')
    }
    if ($Setup) {
        Ensure-AndroidSdkPackages -SdkPath $sdk -CompileSdk $compileSdk
    }
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    Ensure-LocalPropertiesSdk -SdkPath $sdk
    Write-Host ('Android SDK: ' + $sdk) -ForegroundColor DarkGray
    $platformDir = Get-ChildItem -LiteralPath (Join-Path $sdk 'platforms') -Directory -Filter ("android-" + $compileSdk + '*') -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $platformDir) {
        Write-Host ('WARNING: Android SDK Platform ' + $compileSdk + ' not found; run ".\build.ps1 -Setup" or install it in Android Studio SDK Manager.') -ForegroundColor Yellow
    }

    Ensure-GradleDistributionCached
}

if ($SkipDeps) {
    if (-not (Test-Path -LiteralPath (Join-Path $ProjectRoot 'node_modules'))) {
        Fail 'node_modules not found but -SkipDeps was specified. Run without -SkipDeps or run npm install first.'
    }
    Write-Host 'Skipping npm install (-SkipDeps).' -ForegroundColor DarkGray
} elseif (Test-NeedsNpmInstall) {
    Write-Host 'node_modules is missing or stale; running npm install...' -ForegroundColor DarkGray
    Invoke-Tool -FilePath $npmCmd -Arguments @('install', '--no-audit', '--no-fund')
} else {
    Write-Host 'Dependencies look up to date; skipping npm install.' -ForegroundColor DarkGray
}

if ($Setup) {
    Write-Step 'Checking VS Code recommended extensions (redhat.java, Vue.volar)'
    Ensure-VscodeExtensions

    Write-Step 'Exporting Android compile JARs for VS Code Java IntelliSense'
    Push-Location -LiteralPath (Join-Path $ProjectRoot 'android')
    try {
        Invoke-Tool -FilePath '.\gradlew.bat' -Arguments @(':app:exportVscodeJavaLibs', '--console=plain', $gradleJavaHomeArg)
    } finally {
        Pop-Location
    }

    Write-Step 'Verifying VS Code Java IntelliSense libs'
    Verify-VscodeJavaLibs

    $elapsed = [math]::Round(((Get-Date) - $script:StartedAt).TotalSeconds, 1)
    Write-Host ''
    Write-Host ('ClassUp VS Code one-click setup finished in ' + $elapsed + ' s.') -ForegroundColor Green
    Write-Host 'Android Studio config was NOT modified (zero conflict).' -ForegroundColor DarkGray
    Write-Host 'If a previously opened Java file still shows red squiggles, press Ctrl+Shift+P -> "Java: Clean Java Language Server Workspace" -> "Restart and delete".' -ForegroundColor Cyan
    exit 0
}

if ($SyncVscode) {
    Write-Step 'Exporting Android compile JARs for VS Code Java IntelliSense'
    Push-Location -LiteralPath (Join-Path $ProjectRoot 'android')
    try {
        Invoke-Tool -FilePath '.\gradlew.bat' -Arguments @(':app:exportVscodeJavaLibs', '--console=plain', $gradleJavaHomeArg)
    } finally {
        Pop-Location
    }
    Verify-VscodeJavaLibs
    $elapsed = [math]::Round(((Get-Date) - $script:StartedAt).TotalSeconds, 1)
    Write-Host ''
    Write-Host ('VS Code Java IntelliSense synced in ' + $elapsed + ' s.') -ForegroundColor Green
    Write-Host 'Next: reload VS Code (or run "Java: Clean Java Language Server Workspace") so redhat.java picks up android/.vscode-libs/*.jar.' -ForegroundColor Cyan
    exit 0
}

# ---------------------------------------------------------------------------
# 2. Web build
# ---------------------------------------------------------------------------
Write-Step 'Building web app (vue-tsc + vite)'
Invoke-Tool -FilePath $npmCmd -Arguments @('run', 'build')
if (-not (Test-Path -LiteralPath (Join-Path $ProjectRoot 'dist\index.html'))) {
    Fail 'Web build finished but dist\index.html was not created.'
}
Write-Host ('Web assets: ' + (Join-Path $ProjectRoot 'dist')) -ForegroundColor DarkGray

if ($WebOnly) {
    Write-Host ''
    Write-Host ('Web build finished in ' + [math]::Round(((Get-Date) - $script:StartedAt).TotalSeconds, 1) + ' s.') -ForegroundColor Green
    exit 0
}

# ---------------------------------------------------------------------------
# 3. Sync Capacitor Android
# ---------------------------------------------------------------------------
Write-Step 'Syncing Capacitor Android'
$npxCmd = Get-CommandPath 'npx.cmd'
if (-not $npxCmd) { $npxCmd = Get-CommandPath 'npx' }
if (-not $npxCmd) { Fail 'npx not found. Reinstall Node.js and reopen the terminal.' }
Invoke-Tool -FilePath $npxCmd -Arguments @('cap', 'sync', 'android')

# ---------------------------------------------------------------------------
# 4. Gradle build
# ---------------------------------------------------------------------------
$buildLabel = if ($Release) { 'release (unsigned)' } else { 'debug' }
Write-Step ('Building ' + $buildLabel + ' APK with Gradle')
Push-Location -LiteralPath (Join-Path $ProjectRoot 'android')
try {
    $gradleArgs = @()
    if ($Clean) { $gradleArgs += 'clean' }
    if ($Release) { $gradleArgs += ':app:assembleRelease' }
    else {
        $gradleArgs += ':app:assembleDebug'
        if (Test-Path -LiteralPath (Join-Path $ProjectRoot 'android\.vscode-libs')) {
            $gradleArgs += ':app:exportVscodeJavaLibs'
        }
    }
    $gradleArgs += '--console=plain'
    if ($gradleJavaHomeArg) { $gradleArgs += $gradleJavaHomeArg }
    Invoke-Tool -FilePath '.\gradlew.bat' -Arguments $gradleArgs
} finally {
    Pop-Location
}

# ---------------------------------------------------------------------------
# 5. Copy APK to project root
# ---------------------------------------------------------------------------
Write-Step 'Copying APK'
$version = (Get-Content -LiteralPath (Join-Path $ProjectRoot 'package.json') -Raw | ConvertFrom-Json).version
if ($Release) {
    $builtApk = Join-Path $ProjectRoot 'android\app\build\outputs\apk\release\app-release-unsigned.apk'
    $apkName = 'ClassUp-v' + $version + '-unsigned.apk'
} else {
    $builtApk = Join-Path $ProjectRoot 'android\app\build\outputs\apk\debug\app-debug.apk'
    $apkName = 'ClassUp-v' + $version + '-debug.apk'
}
if (-not (Test-Path -LiteralPath $builtApk)) {
    Fail ('Built APK not found: ' + $builtApk)
}
$script:ApkPath = Join-Path $ProjectRoot $apkName
Copy-Item -LiteralPath $builtApk -Destination $script:ApkPath -Force
if (-not $Release) {
    Copy-Item -LiteralPath $builtApk -Destination (Join-Path $ProjectRoot 'ClassUp-debug.apk') -Force
}
$sizeMb = [math]::Round((Get-Item -LiteralPath $script:ApkPath).Length / 1MB, 2)
Write-Host ('APK: ' + $script:ApkPath + ' (' + $sizeMb + ' MB)') -ForegroundColor Green
if ($Release) {
    Write-Host 'Release APK is unsigned. Sign it with your release keystore before publishing (see docs/RELEASE-*.md).' -ForegroundColor Yellow
}

# ---------------------------------------------------------------------------
# 6. Optional install
# ---------------------------------------------------------------------------
if ($Install) {
    Write-Step 'Installing debug APK'
    $adb = Get-CommandPath 'adb'
    if (-not $adb) {
        $adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
    }
    if (-not (Test-Path -LiteralPath $adb)) {
        Fail 'adb not found. Install Android SDK Platform-Tools and make sure adb is on PATH.'
    }
    $serials = @()
    foreach ($line in (& $adb devices)) {
        if ($line -match '^(\S+)\s+device$') { $serials += $Matches[1] }
    }
    if ($serials.Count -eq 0) {
        Fail 'No authorized Android device/emulator found. Start an emulator or connect a phone and check "adb devices".'
    }
    $targetDevice = $Device
    if (-not $targetDevice) {
        if ($serials.Count -eq 1) {
            $targetDevice = $serials[0]
        } else {
            $emulators = @($serials | Where-Object { $_ -like 'emulator-*' })
            if ($emulators.Count -eq 1) {
                $targetDevice = $emulators[0]
            } else {
                Fail ('Multiple devices connected: ' + ($serials -join ', ') + '. Re-run with -Device <serial>.')
            }
        }
    }
    Write-Host ('Device: ' + $targetDevice) -ForegroundColor DarkGray
    Invoke-Tool -FilePath $adb -Arguments @('-s', $targetDevice, 'install', '-r', $script:ApkPath)
    Invoke-Tool -FilePath $adb -Arguments @('-s', $targetDevice, 'shell', 'am', 'start', '-n', ((Get-AppId) + '/.MainActivity'))
}

$elapsed = [math]::Round(((Get-Date) - $script:StartedAt).TotalSeconds, 1)
Write-Host ''
Write-Host ('Build finished in ' + $elapsed + ' s.') -ForegroundColor Green
if ($script:ApkPath) {
    Write-Host ('APK: ' + $script:ApkPath) -ForegroundColor Green
}
exit 0
