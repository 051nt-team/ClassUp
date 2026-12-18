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

.EXAMPLE
    .\build.ps1

.EXAMPLE
    .\build.ps1 -Install

.EXAMPLE
    .\build.ps1 -Release

.EXAMPLE
    .\build.ps1 -SyncVscode
#>
[CmdletBinding()]
param(
    [switch]$Release,
    [switch]$WebOnly,
    [switch]$Install,
    [string]$Device = '',
    [switch]$Clean,
    [switch]$SkipDeps,
    [switch]$SyncVscode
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
if ($SyncVscode -and ($Release -or $WebOnly -or $Install)) {
    Write-Host 'ERROR: -SyncVscode cannot be combined with -Release, -WebOnly, or -Install.' -ForegroundColor Red
    exit 1
}

$script:Step = 0
if ($SyncVscode) { $script:TotalSteps = 2 }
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
Write-Host 'ClassUp one-click build' -ForegroundColor Green
Write-Host ('Project: ' + $ProjectRoot)

# ---------------------------------------------------------------------------
# 1. Environment + dependencies
# ---------------------------------------------------------------------------
Write-Step 'Checking environment and dependencies'
Resolve-Node

$npmCmd = Get-CommandPath 'npm.cmd'
if (-not $npmCmd) { $npmCmd = Get-CommandPath 'npm' }
if (-not $npmCmd) { Fail 'npm not found. Reinstall Node.js 22 LTS and reopen the terminal.' }

if (-not $WebOnly) {
    $jdk = Resolve-Jdk21
    if (-not $jdk) {
        Fail 'JDK 21 not found. Install JDK 21 or set JAVA_HOME to a JDK 21 directory (for example C:\Users\<you>\.jdks\microsoft-jdk-21).'
    }
    $env:JAVA_HOME = $jdk
    $env:Path = (Join-Path $jdk 'bin') + ';' + $env:Path
    Write-Host ('JDK: ' + $jdk + ' (21)') -ForegroundColor DarkGray

    $sdk = Resolve-AndroidSdk
    if (-not $sdk) {
        Fail 'Android SDK not found. Install Android Studio/SDK (Platform 37) or set ANDROID_HOME.'
    }
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    Write-Host ('Android SDK: ' + $sdk) -ForegroundColor DarkGray
    $platform37 = Get-ChildItem -LiteralPath (Join-Path $sdk 'platforms') -Directory -Filter 'android-37*' -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $platform37) {
        Write-Host 'WARNING: Android SDK Platform 37 not found; install it in Android Studio SDK Manager if the build fails.' -ForegroundColor Yellow
    }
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

if ($SyncVscode) {
    Write-Step 'Exporting Android compile JARs for VS Code Java IntelliSense'
    Push-Location -LiteralPath (Join-Path $ProjectRoot 'android')
    try {
        Invoke-Tool -FilePath '.\gradlew.bat' -Arguments @(':app:exportVscodeJavaLibs', '--console=plain')
    } finally {
        Pop-Location
    }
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
    else { $gradleArgs += ':app:assembleDebug' }
    $gradleArgs += '--console=plain'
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
