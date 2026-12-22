#requires -Version 7.0
<#
Local, network-free tests for build-ios.ps1 and the iOS build workflow.

Requirements:
  * PowerShell 7
  * Git for Windows
  * Python 3 with PyYAML (python -m pip install -r tests/requirements.txt)

The tests use real temporary Git repositories and a fake GitHub CLI. They never
contact GitHub and never run xcodebuild. The real macOS build is verified only by
GitHub Actions after the change is pushed.
#>
$ErrorActionPreference = 'Stop'
$script:TestRoot = $PSScriptRoot
$script:ProjectRoot = Split-Path -Parent $PSScriptRoot
$script:BuildScript = Join-Path $script:ProjectRoot 'build-ios.ps1'
$script:Passed = 0
$script:Failed = 0
$script:Failures = New-Object System.Collections.Generic.List[string]
$script:OriginalPath = $env:PATH
$script:OriginalLocation = Get-Location
$script:OriginalTestFlag = $env:IOS_BUILD_TEST
$script:TempRoot = Join-Path ([System.IO.Path]::GetTempPath()) ('classup-tests-' + [guid]::NewGuid().ToString('N'))

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) { throw $Message }
}

function Assert-Equal {
    param($Actual, $Expected, [string]$Message)
    if ($Actual -ne $Expected) {
        throw ("{0} (actual={1}, expected={2})" -f $Message, $Actual, $Expected)
    }
}

function Assert-Match {
    param([string]$Text, [string]$Pattern, [string]$Message)
    if ($Text -notmatch $Pattern) { throw $Message }
}

function Assert-Throws {
    param([scriptblock]$Action, [string]$Pattern = '')
    $caught = $null
    try {
        & $Action | Out-Null
    } catch {
        $caught = $_.Exception.Message
    }
    if ($null -eq $caught) {
        throw 'Expected the operation to fail, but it completed successfully.'
    }
    if (-not [string]::IsNullOrWhiteSpace($Pattern) -and $caught -notmatch $Pattern) {
        throw ("Exception did not match '{0}'. Actual: {1}" -f $Pattern, $caught)
    }
}

function Test-Case {
    param([string]$Name, [scriptblock]$Body)
    try {
        & $Body
        $script:Passed++
        Write-Host ("PASS: " + $Name) -ForegroundColor Green
    } catch {
        $script:Failed++
        $script:Failures.Add($Name + ': ' + $_.Exception.Message)
        Write-Host ("FAIL: " + $Name + ' -> ' + $_.Exception.Message) -ForegroundColor Red
    }
}

function Invoke-Git {
    param([string]$Path, [string[]]$Arguments)
    $output = & git -C $Path @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw ("git failed in {0}: git {1}`n{2}" -f $Path, ($Arguments -join ' '), ($output -join [Environment]::NewLine))
    }
    return $output
}

function New-GitFixture {
    param([string]$Branch = 'ios-initial-port')
    $root = Join-Path $script:TempRoot ('git-' + [guid]::NewGuid().ToString('N'))
    $bare = Join-Path $root 'remote.git'
    $work = Join-Path $root 'work'
    New-Item -ItemType Directory -Path $root -Force | Out-Null
    & git init --bare -q $bare
    if ($LASTEXITCODE -ne 0) { throw 'git init --bare failed' }
    & git init -q -b $Branch $work
    if ($LASTEXITCODE -ne 0) { throw 'git init work failed' }
    $null = Invoke-Git -Path $work -Arguments @('config', 'user.name', 'ClassUp Test')
    $null = Invoke-Git -Path $work -Arguments @('config', 'user.email', 'classup-test@example.invalid')
    Set-Content -LiteralPath (Join-Path $work 'README.md') -Value 'initial' -Encoding utf8
    $null = Invoke-Git -Path $work -Arguments @('add', 'README.md')
    $null = Invoke-Git -Path $work -Arguments @('commit', '-qm', 'initial')
    $null = Invoke-Git -Path $work -Arguments @('remote', 'add', 'origin', $bare)
    $null = Invoke-Git -Path $work -Arguments @('push', '-q', '-u', 'origin', $Branch)
    return [pscustomobject]@{ Root = $root; Bare = $bare; Work = $work; Branch = $Branch }
}

function New-TestIpa {
    param([string]$Path, [switch]$OmitWidget)
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [System.IO.Compression.ZipFile]::Open($Path, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        $entries = @('Payload/App.app/Info.plist', 'Payload/App.app/App')
        if (-not $OmitWidget) {
            $entries += 'Payload/App.app/PlugIns/ClassUpWidget.appex/Info.plist'
        }
        foreach ($entryName in $entries) {
            $entry = $archive.CreateEntry($entryName)
            $stream = $entry.Open()
            try {
                $bytes = [System.Text.Encoding]::UTF8.GetBytes('test')
                $stream.Write($bytes, 0, $bytes.Length)
            } finally {
                $stream.Dispose()
            }
        }
    } finally {
        $archive.Dispose()
    }
}

function Set-FakeGhEnvironment {
    param(
        [string]$StateDirectory,
        [string]$IpaName = 'ClassUp-ios-unsigned.ipa'
    )
    $flags = @(
        'FAKE_GH_AUTH_FAIL', 'FAKE_GH_MISSING_WORKFLOW', 'FAKE_GH_WORKFLOW_DISABLED',
        'FAKE_GH_DISPATCH_NO_URL', 'FAKE_GH_DOWNLOAD_FAIL', 'FAKE_GH_OMIT_WIDGET',
        'FAKE_GH_RUN_CONCLUSION'
    )
    foreach ($flag in $flags) {
        [Environment]::SetEnvironmentVariable($flag, $null, 'Process')
    }
    $env:FAKE_GH_STATE = $StateDirectory
    $env:FAKE_GH_RUN_ID = '4242'
    $env:FAKE_GH_RUN_CONCLUSION = 'success'
    $env:FAKE_GH_REPO = 'HanafudaStore/ClassUp_iOS'
    $env:FAKE_GH_IPA_NAME = $IpaName
}

function New-FakeScenario {
    $directory = Join-Path $script:TempRoot ('fake-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $directory -Force | Out-Null
    Set-FakeGhEnvironment -StateDirectory $directory
    return $directory
}

function Install-FakeGh {
    $bin = Join-Path $script:TempRoot 'fake-bin'
    New-Item -ItemType Directory -Path $bin -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $script:TestRoot 'fake-gh.ps1') -Destination (Join-Path $bin 'fake-gh.ps1') -Force
    $pwshPath = (Get-Process -Id $PID).Path
    if ($IsWindows) {
        $wrapper = "@echo off`r`n`"$pwshPath`" -NoProfile -File `"%~dp0fake-gh.ps1`" %*`r`nexit /b %ERRORLEVEL%`r`n"
        Set-Content -LiteralPath (Join-Path $bin 'gh.cmd') -Value $wrapper -Encoding ascii -NoNewline
        $env:PATH = $bin + [System.IO.Path]::PathSeparator + $env:PATH
    } else {
        $wrapper = "#!/usr/bin/env bash`nexec `"$pwshPath`" -NoProfile -File `"`$(dirname `"`$0`")/fake-gh.ps1`" `"`$@`"`n"
        $ghPath = Join-Path $bin 'gh'
        Set-Content -LiteralPath $ghPath -Value $wrapper -Encoding utf8 -NoNewline
        & chmod +x $ghPath
        $env:PATH = $bin + [System.IO.Path]::PathSeparator + $env:PATH
    }
    return $bin
}

$exitCode = 0
try {
    New-Item -ItemType Directory -Path $script:TempRoot -Force | Out-Null
    $projectOutputCleanup = New-Object System.Collections.Generic.List[string]

    # ------------------------------------------------------------------
    # 1. PowerShell syntax and parameter interface
    # ------------------------------------------------------------------
    Test-Case -Name 'PowerShell syntax parses without errors' -Body {
        $tokens = $null
        $errors = $null
        [System.Management.Automation.Language.Parser]::ParseFile($script:BuildScript, [ref]$tokens, [ref]$errors) | Out-Null
        Assert-Equal $errors.Count 0 ('Parser errors: ' + (($errors | ForEach-Object { $_.Message }) -join '; '))
    }

    Test-Case -Name 'Required parameters are exposed, including -Debug' -Body {
        $command = Get-Command -Name $script:BuildScript -ErrorAction Stop
        foreach ($name in @('Setup', 'Debug', 'Release', 'Status', 'Download', 'Clean', 'Branch')) {
            Assert-True $command.Parameters.ContainsKey($name) ("Missing parameter: " + $name)
        }
    }

    $env:IOS_BUILD_TEST = '1'
    . $script:BuildScript

    # ------------------------------------------------------------------
    # 2. Config and project-specific settings
    # ------------------------------------------------------------------
    Test-Case -Name 'ios-build.psd1 loads with the expected project settings' -Body {
        Assert-Equal $script:Settings.WorkflowFile 'build-ios-ipa.yml' 'WorkflowFile'
        Assert-Equal $script:Settings.Scheme 'App' 'Scheme'
        Assert-Equal $script:Settings.ArtifactName 'classup-ios-unsigned-ipa' 'ArtifactName'
        Assert-Equal $script:Settings.IpaFileName 'ClassUp-ios-unsigned.ipa' 'IpaFileName'
        Assert-Equal $script:Settings.OutputDirectory 'dist/ios' 'OutputDirectory'
        Assert-Equal $script:Settings.WidgetExtensionName 'ClassUpWidget.appex' 'WidgetExtensionName'
    }

    Test-Case -Name 'Output paths cannot escape the project directory' -Body {
        Assert-Throws { Get-ProjectChildPath -RelativePath '..\outside' -Description 'test' } '不在项目目录'
        Assert-Throws { Get-ProjectChildPath -RelativePath 'C:\outside' -Description 'test' } '相对路径'
    }

    # ------------------------------------------------------------------
    # 3. Workflow YAML / static build policy
    # ------------------------------------------------------------------
    Test-Case -Name 'Workflow YAML parses and passes structural security/build checks' -Body {
        $python = Get-Command python -ErrorAction SilentlyContinue
        if ($null -eq $python) { $python = Get-Command python3 -ErrorAction SilentlyContinue }
        if ($null -eq $python) { throw 'Python 3 is required to validate the workflow YAML.' }
        $output = & $python.Source (Join-Path $script:TestRoot 'validate_workflow.py') 2>&1 | Out-String
        Assert-Equal $LASTEXITCODE 0 $output
        Assert-Match $output 'PASS:' 'Workflow validator did not report PASS.'
    }

    # ------------------------------------------------------------------
    # 4. Xcode scheme, Widget, versions and App Groups
    # ------------------------------------------------------------------
    Test-Case -Name 'Shared App scheme and Widget embedding configuration are consistent' -Body {
        $schemePath = Join-Path $script:ProjectRoot 'ios\App\App.xcodeproj\xcshareddata\xcschemes\App.xcscheme'
        Assert-True (Test-Path -LiteralPath $schemePath) 'Shared App.xcscheme is missing.'
        [xml]$scheme = Get-Content -LiteralPath $schemePath -Raw
        $references = @($scheme.SelectNodes('//BuildableReference'))
        $appRef = @($references | Where-Object { $_.BlueprintName -eq 'App' -and $_.BuildableName -eq 'App.app' })
        Assert-True ($appRef.Count -ge 1) 'App.xcscheme does not contain the App buildable.'
        $blueprintId = $appRef[0].BlueprintIdentifier
        $pbx = Get-Content -LiteralPath (Join-Path $script:ProjectRoot 'ios\App\App.xcodeproj\project.pbxproj') -Raw
        Assert-Match $pbx ([regex]::Escape($blueprintId) + ' /\* App \*/') 'App target ID does not match the shared scheme.'
        Assert-Match $pbx 'ClassUpWidget\.appex in Embed App Extensions' 'Widget embed phase is missing.'
        Assert-Match $pbx 'dstSubfolderSpec = 13' 'Widget embed phase is not PlugIns.'
        Assert-Match $pbx 'MARKETING_VERSION = 1\.5\.2;' 'Widget/App marketing version is missing.'
        Assert-Match $pbx 'INFOPLIST_FILE = WidgetExtension/Info\.plist;' 'Widget custom Info.plist setting is missing.'
        Assert-Match $pbx 'GENERATE_INFOPLIST_FILE = NO;' 'Widget generated Info.plist should be disabled.'
        Assert-True ($pbx -notmatch 'INFOPLIST_KEY_NSExtension_NSExtensionPointIdentifier') 'Obsolete generated NSExtension setting is still present.'
        Assert-Match $pbx 'CODE_SIGN_ENTITLEMENTS = App/App\.entitlements' 'App entitlements setting is missing.'
        Assert-Match $pbx 'CODE_SIGN_ENTITLEMENTS = WidgetExtension/WidgetExtension\.entitlements' 'Widget entitlements setting is missing.'
    }

    Test-Case -Name 'Info.plist and both entitlements preserve arm64 and App Groups' -Body {
        $appInfo = Get-Content -LiteralPath (Join-Path $script:ProjectRoot 'ios\App\App\Info.plist') -Raw
        Assert-Match $appInfo '<string>arm64</string>' 'App Info.plist must require arm64.'
        Assert-True ($appInfo -notmatch '<string>armv7</string>') 'App Info.plist still requires obsolete armv7.'
        $widgetInfo = Get-Content -LiteralPath (Join-Path $script:ProjectRoot 'ios\App\WidgetExtension\Info.plist') -Raw
        Assert-Match $widgetInfo '<key>NSExtension</key>' 'Widget Info.plist is missing NSExtension.'
        Assert-Match $widgetInfo '<key>NSExtensionPointIdentifier</key>' 'Widget Info.plist is missing NSExtensionPointIdentifier.'
        Assert-Match $widgetInfo '<string>com\.apple\.widgetkit-extension</string>' 'Widget extension point is not configured.'
        foreach ($relative in @('ios\App\App\App.entitlements', 'ios\App\WidgetExtension\WidgetExtension.entitlements')) {
            $text = Get-Content -LiteralPath (Join-Path $script:ProjectRoot $relative) -Raw
            Assert-Match $text '<key>com\.apple\.security\.application-groups</key>' ('Missing App Group key in ' + $relative)
            Assert-Match $text '<string>group\.com\.classup\.app</string>' ('Missing App Group value in ' + $relative)
        }
    }

    # ------------------------------------------------------------------
    # 5. IPA ZIP structure validation (synthetic, no Xcode needed)
    # ------------------------------------------------------------------
    Test-Case -Name 'IPA structure validator requires Payload/App.app and the Widget PlugIns path' -Body {
        $validIpa = Join-Path $script:TempRoot 'valid.ipa'
        New-TestIpa -Path $validIpa
        $result = Test-IpaStructure -IpaPath $validIpa -AppBundleName 'App.app'
        Assert-True $result.Valid 'Synthetic IPA with Widget was rejected.'
        Assert-Equal $result.Missing.Count 0 'Synthetic IPA reported missing entries.'
        $missingWidgetIpa = Join-Path $script:TempRoot 'missing-widget.ipa'
        New-TestIpa -Path $missingWidgetIpa -OmitWidget
        $bad = Test-IpaStructure -IpaPath $missingWidgetIpa -AppBundleName 'App.app'
        Assert-True (-not $bad.Valid) 'IPA without Widget was accepted.'
        Assert-Match ($bad.Missing -join ',') 'ClassUpWidget\.appex' 'Missing Widget was not reported.'
    }

    # ------------------------------------------------------------------
    # 6. Git state checks with real repositories
    # ------------------------------------------------------------------
    Test-Case -Name 'Git checks accept clean pushed branches and reject dirty/ahead/missing branches' -Body {
        $fixture = New-GitFixture
        Push-Location $fixture.Work
        try {
            $context = Get-GitContext
            Assert-True (-not $context.IsDirty) 'Fresh fixture should be clean.'
            $state = Assert-GitReadyForBuild -Context $context -TargetBranch $fixture.Branch -Remote 'origin'
            Assert-True $state.ComparedWithHead 'Current branch should be compared with HEAD.'
            Assert-True $state.Pushed 'Current clean branch should be considered pushed.'

            Set-Content -LiteralPath (Join-Path $fixture.Work 'README.md') -Value 'dirty' -Encoding utf8
            $dirtyContext = Get-GitContext
            Assert-True $dirtyContext.IsDirty 'Modified file should mark the worktree dirty.'
            Assert-Throws { Assert-GitReadyForBuild -Context $dirtyContext -TargetBranch $fixture.Branch -Remote 'origin' } '未提交修改'

            $null = Invoke-Git -Path $fixture.Work -Arguments @('checkout', '--', 'README.md')
            Set-Content -LiteralPath (Join-Path $fixture.Work 'untracked.txt') -Value 'untracked' -Encoding utf8
            $untrackedContext = Get-GitContext
            Assert-True $untrackedContext.IsDirty 'Untracked file should mark the worktree dirty.'
            Assert-Throws { Assert-GitReadyForBuild -Context $untrackedContext -TargetBranch $fixture.Branch -Remote 'origin' } '未跟踪'
            Remove-Item -LiteralPath (Join-Path $fixture.Work 'untracked.txt') -Force
            Set-Content -LiteralPath (Join-Path $fixture.Work 'README.md') -Value 'ahead' -Encoding utf8
            $null = Invoke-Git -Path $fixture.Work -Arguments @('add', 'README.md')
            $null = Invoke-Git -Path $fixture.Work -Arguments @('commit', '-qm', 'ahead')
            $aheadContext = Get-GitContext
            Assert-Throws { Assert-GitReadyForBuild -Context $aheadContext -TargetBranch $fixture.Branch -Remote 'origin' } '尚未推送'

            Assert-Throws { Assert-GitReadyForBuild -Context $aheadContext -TargetBranch 'missing-branch' -Remote 'origin' } '不存在'
            Assert-Throws { Assert-ValidBranchName -BranchName 'bad..name' -GitPath $aheadContext.GitPath } 'Git 不接受'
        } finally {
            Pop-Location
        }
    }

    Test-Case -Name 'Git checks ignore line-ending-only index stat differences' -Body {
        $fixture = New-GitFixture
        Push-Location $fixture.Work
        try {
            $null = Invoke-Git -Path $fixture.Work -Arguments @('config', 'core.autocrlf', 'true')
            Remove-Item -LiteralPath (Join-Path $fixture.Work 'README.md') -Force
            $null = Invoke-Git -Path $fixture.Work -Arguments @('checkout', '--', 'README.md')

            # Re-write the same logical content with LF. Git's clean filter sees
            # no content change, but the index stat cache was recorded for CRLF.
            $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
            [System.IO.File]::WriteAllText((Join-Path $fixture.Work 'README.md'), "initial`n", $utf8NoBom)

            $rawDiff = @(& git -C $fixture.Work diff --name-only -- README.md 2>$null)
            Assert-Equal $rawDiff.Count 0 'Fixture should have no content-level diff.'
            $context = Get-GitContext
            Assert-True (-not $context.IsDirty) 'Line-ending-only stat changes must not mark the worktree dirty.'
            $state = Assert-GitReadyForBuild -Context $context -TargetBranch $fixture.Branch -Remote 'origin'
            Assert-True $state.Pushed 'Line-ending-only fixture should still be considered pushed.'
        } finally {
            Pop-Location
        }
    }

    Test-Case -Name 'Git checks reject behind and diverged branches' -Body {
        $fixture = New-GitFixture
        $other = Join-Path $fixture.Root 'other'
        & git clone -q -b $fixture.Branch $fixture.Bare $other
        if ($LASTEXITCODE -ne 0) { throw 'git clone failed' }
        $null = Invoke-Git -Path $other -Arguments @('config', 'user.name', 'ClassUp Test')
        $null = Invoke-Git -Path $other -Arguments @('config', 'user.email', 'classup-test@example.invalid')
        Set-Content -LiteralPath (Join-Path $other 'README.md') -Value 'remote update' -Encoding utf8
        $null = Invoke-Git -Path $other -Arguments @('add', 'README.md')
        $null = Invoke-Git -Path $other -Arguments @('commit', '-qm', 'remote update')
        $null = Invoke-Git -Path $other -Arguments @('push', '-q')

        Push-Location $fixture.Work
        try {
            $behindContext = Get-GitContext
            Assert-Throws { Assert-GitReadyForBuild -Context $behindContext -TargetBranch $fixture.Branch -Remote 'origin' } '落后远程'
            Set-Content -LiteralPath (Join-Path $fixture.Work 'README.md') -Value 'local update' -Encoding utf8
            $null = Invoke-Git -Path $fixture.Work -Arguments @('add', 'README.md')
            $null = Invoke-Git -Path $fixture.Work -Arguments @('commit', '-qm', 'local update')
            $divergedContext = Get-GitContext
            Assert-Throws { Assert-GitReadyForBuild -Context $divergedContext -TargetBranch $fixture.Branch -Remote 'origin' } '已分叉'
        } finally {
            Pop-Location
        }
    }

    Test-Case -Name 'Git checks reject a non-repository directory' -Body {
        $notRepo = Join-Path $script:TempRoot 'not-a-repo'
        New-Item -ItemType Directory -Path $notRepo -Force | Out-Null
        Push-Location $notRepo
        try {
            Assert-Throws { Get-GitContext } '不是 Git 仓库'
        } finally {
            Pop-Location
        }
    }

    # ------------------------------------------------------------------
    # 7. Fake GitHub CLI: setup, workflow discovery, dispatch, status, download
    # ------------------------------------------------------------------
    $fakeBin = Install-FakeGh
    $setupFixture = New-GitFixture

    Test-Case -Name 'Setup succeeds with fake authenticated GitHub CLI' -Body {
        $null = New-FakeScenario
        Push-Location $setupFixture.Work
        try {
            $output = @(& { Invoke-Setup } 6>&1) -join "`n"
            Assert-Match $output 'Setup checks passed\.' 'Setup did not report success.'
            Assert-Match $output 'Repository: HanafudaStore/ClassUp_iOS' 'Repository was not reported.'
            Assert-Match $output 'Workflow: \.github/workflows/build-ios-ipa\.yml \(active\)' 'Workflow was not reported.'
        } finally {
            Pop-Location
        }
    }

    Test-Case -Name 'Authentication and default-branch workflow failures are actionable' -Body {
        $state = New-FakeScenario
        $env:FAKE_GH_AUTH_FAIL = '1'
        Assert-Throws { Assert-GhAuthenticated -GhPath (Get-ToolPath 'gh') } '尚未登录'
        [Environment]::SetEnvironmentVariable('FAKE_GH_AUTH_FAIL', $null, 'Process')

        $env:FAKE_GH_MISSING_WORKFLOW = '1'
        Assert-Throws {
            Get-WorkflowInfo -Repository 'HanafudaStore/ClassUp_iOS' -DefaultBranch 'main'
        } '默认分支'
        [Environment]::SetEnvironmentVariable('FAKE_GH_MISSING_WORKFLOW', $null, 'Process')

        $env:FAKE_GH_WORKFLOW_DISABLED = '1'
        Assert-Throws {
            Get-WorkflowInfo -Repository 'HanafudaStore/ClassUp_iOS' -DefaultBranch 'main'
        } '不是 active'
        [Environment]::SetEnvironmentVariable('FAKE_GH_WORKFLOW_DISABLED', $null, 'Process')
    }

    Test-Case -Name 'Workflow dispatch passes configured inputs and parses the returned run ID' -Body {
        $state = New-FakeScenario
        $environment = [pscustomobject]@{
            Repository = [pscustomobject]@{
                NameWithOwner = 'HanafudaStore/ClassUp_iOS'
                DefaultBranch = 'main'
            }
        }
        $runId = Invoke-WorkflowDispatch -Environment $environment -TargetBranch 'ios-initial-port' -Configuration 'Release'
        Assert-Equal $runId 4242 'Run ID should come from the dispatch URL.'
        $calls = @(Get-Content -LiteralPath (Join-Path $state 'gh-calls.log'))
        $dispatchLine = @($calls | Where-Object { $_ -like 'workflow|run|*' } | Select-Object -First 1)
        Assert-True ($dispatchLine.Count -eq 1) 'gh workflow run was not called.'
        Assert-Match $dispatchLine[0] 'branch=ios-initial-port' 'Branch input was not passed.'
        Assert-Match $dispatchLine[0] 'configuration=Release' 'Configuration input was not passed.'
        Assert-Match $dispatchLine[0] 'artifact_name=classup-ios-unsigned-ipa' 'Artifact name input was not passed.'
        Assert-Match $dispatchLine[0] 'ipa_name=ClassUp-ios-unsigned\.ipa' 'IPA file name input was not passed.'
    }

    Test-Case -Name 'Workflow dispatch falls back to polling gh run list when no URL is returned' -Body {
        $null = New-FakeScenario
        $env:FAKE_GH_DISPATCH_NO_URL = '1'
        try {
            $environment = [pscustomobject]@{
                Repository = [pscustomobject]@{
                    NameWithOwner = 'HanafudaStore/ClassUp_iOS'
                    DefaultBranch = 'main'
                }
            }
            $runId = Invoke-WorkflowDispatch -Environment $environment -TargetBranch 'ios-initial-port' -Configuration 'Release'
            Assert-Equal $runId 4242 'Polling fallback should discover the new run ID.'
        } finally {
            [Environment]::SetEnvironmentVariable('FAKE_GH_DISPATCH_NO_URL', $null, 'Process')
        }
    }

    Test-Case -Name 'Status reads gh run view and reports job/step state' -Body {
        $state = New-FakeScenario
        Set-Content -LiteralPath (Join-Path $state 'dispatched') -Value '1' -Encoding ascii
        Push-Location $setupFixture.Work
        try {
            $output = @(& { Invoke-Status } 6>&1) -join "`n"
            Assert-Match $output 'Run: #7' 'Status did not show the latest run.'
            Assert-Match $output 'Status: completed / success' 'Status did not show the run state.'
            Assert-Match $output 'Job: macOS unsigned build' 'Status did not show the job state.'
        } finally {
            Pop-Location
        }
    }

    Test-Case -Name 'Download retrieves the latest successful artifact into the configured output' -Body {
        $state = New-FakeScenario
        Set-Content -LiteralPath (Join-Path $state 'dispatched') -Value '1' -Encoding ascii
        $originalOutput = $script:Settings.OutputDirectory
        $relativeOutput = 'dist/ios-download-test-' + [guid]::NewGuid().ToString('N')
        $script:Settings.OutputDirectory = $relativeOutput
        $outputPath = Get-ProjectChildPath -RelativePath $relativeOutput -Description 'test output'
        $projectOutputCleanup.Add($outputPath)
        try {
            $output = @(& { Invoke-Download } 6>&1) -join "`n"
            Assert-Match $output 'Download succeeded!' 'Download did not report success.'
            $ipaPath = Join-Path $outputPath $script:Settings.IpaFileName
            Assert-True (Test-Path -LiteralPath $ipaPath) 'Downloaded IPA is missing.'
            $structure = Test-IpaStructure -IpaPath $ipaPath -AppBundleName 'App.app'
            Assert-True $structure.Valid 'Downloaded IPA structure is invalid.'
        } finally {
            $script:Settings.OutputDirectory = $originalOutput
            Remove-Item -LiteralPath $outputPath -Recurse -Force -ErrorAction SilentlyContinue
        }
    }

    # ------------------------------------------------------------------
    # 8. Clean action and full orchestration with a fake CLI
    # ------------------------------------------------------------------
    Test-Case -Name 'Clean removes only the configured iOS output directory' -Body {
        $originalOutput = $script:Settings.OutputDirectory
        $relativeOutput = 'dist/ios-clean-test-' + [guid]::NewGuid().ToString('N')
        $script:Settings.OutputDirectory = $relativeOutput
        $outputPath = Get-ProjectChildPath -RelativePath $relativeOutput -Description 'test output'
        $projectOutputCleanup.Add($outputPath)
        $distRoot = Join-Path $script:ProjectRoot 'dist'
        New-Item -ItemType Directory -Path $distRoot -Force | Out-Null
        $sentinel = Join-Path $distRoot ('ios-clean-sentinel-' + [guid]::NewGuid().ToString('N') + '.txt')
        Set-Content -LiteralPath $sentinel -Value 'must remain' -Encoding ascii
        try {
            New-Item -ItemType Directory -Path $outputPath -Force | Out-Null
            Set-Content -LiteralPath (Join-Path $outputPath 'old.ipa') -Value 'old' -Encoding ascii
            $null = @(& { Invoke-Clean } 6>&1)
            Assert-True (-not (Test-Path -LiteralPath $outputPath)) 'Configured output directory was not removed.'
            Assert-True (Test-Path -LiteralPath $sentinel) 'Clean removed a file outside the configured iOS output directory.'
        } finally {
            $script:Settings.OutputDirectory = $originalOutput
            Remove-Item -LiteralPath $sentinel -Force -ErrorAction SilentlyContinue
        }
    }

    Test-Case -Name 'Full mocked build dispatches, waits, downloads and validates the Widget IPA' -Body {
        $state = New-FakeScenario
        $buildFixture = New-GitFixture
        $originalOutput = $script:Settings.OutputDirectory
        $relativeOutput = 'dist/ios-e2e-test-' + [guid]::NewGuid().ToString('N')
        $script:Settings.OutputDirectory = $relativeOutput
        $outputPath = Get-ProjectChildPath -RelativePath $relativeOutput -Description 'test output'
        $projectOutputCleanup.Add($outputPath)
        Push-Location $buildFixture.Work
        try {
            $output = @(& { Invoke-Build } 6>&1) -join "`n"
            Assert-Match $output 'Build succeeded!' 'Invoke-Build did not report success.'
            Assert-Match $output 'FAKE: watching run 4242' 'gh run watch was not used.'
            $ipaPath = Join-Path $outputPath $script:Settings.IpaFileName
            Assert-True (Test-Path -LiteralPath $ipaPath) 'Built IPA was not placed in the configured output.'
            $structure = Test-IpaStructure -IpaPath $ipaPath -AppBundleName 'App.app'
            Assert-True $structure.Valid 'Built IPA is missing Payload or the Widget PlugIns path.'
            $log = Get-Content -LiteralPath (Join-Path $state 'gh-calls.log') -Raw
            Assert-Match $log 'run\|download\|4242' 'gh run download was not called for the dispatched run.'
        } finally {
            Pop-Location
            $script:Settings.OutputDirectory = $originalOutput
            Remove-Item -LiteralPath $outputPath -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
} catch {
    Write-Host ('TEST HARNESS ERROR: ' + $_.Exception.Message) -ForegroundColor Red
    $script:Failed++
    $script:Failures.Add('harness: ' + $_.Exception.Message)
} finally {
    foreach ($path in @($projectOutputCleanup)) {
        if (-not [string]::IsNullOrWhiteSpace($path) -and (Test-Path -LiteralPath $path)) {
            Remove-Item -LiteralPath $path -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
    $env:PATH = $script:OriginalPath
    [Environment]::SetEnvironmentVariable('IOS_BUILD_TEST', $script:OriginalTestFlag, 'Process')
    foreach ($name in @(
        'FAKE_GH_STATE', 'FAKE_GH_RUN_ID', 'FAKE_GH_RUN_CONCLUSION', 'FAKE_GH_REPO',
        'FAKE_GH_IPA_NAME', 'FAKE_GH_AUTH_FAIL', 'FAKE_GH_MISSING_WORKFLOW',
        'FAKE_GH_WORKFLOW_DISABLED', 'FAKE_GH_DISPATCH_NO_URL', 'FAKE_GH_DOWNLOAD_FAIL',
        'FAKE_GH_OMIT_WIDGET'
    )) {
        [Environment]::SetEnvironmentVariable($name, $null, 'Process')
    }
    Set-Location -LiteralPath $script:OriginalLocation
    Remove-Item -LiteralPath $script:TempRoot -Recurse -Force -ErrorAction SilentlyContinue
}

Write-Host ''
Write-Host ("Tests passed: {0}" -f $script:Passed) -ForegroundColor Green
if ($script:Failed -gt 0) {
    Write-Host ("Tests failed: {0}" -f $script:Failed) -ForegroundColor Red
    foreach ($failure in $script:Failures) {
        Write-Host ('  - ' + $failure) -ForegroundColor Red
    }
    $exitCode = 1
} else {
    Write-Host 'All local tests passed.' -ForegroundColor Green
}
exit $exitCode
