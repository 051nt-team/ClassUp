#requires -Version 7.0
<#
.SYNOPSIS
    Trigger, monitor and download ClassUp's unsigned iOS IPA via GitHub Actions.

.DESCRIPTION
    This script runs on Windows with PowerShell 7. It does NOT compile iOS code
    locally. It verifies local Git state, dispatches the configured GitHub Actions
    workflow on its macOS runner, waits for completion and downloads the IPA.

    Project-specific settings live in ios-build.psd1. The existing Android
    build.ps1 is intentionally left untouched.

.PARAMETER Setup
    Check PowerShell, Git, GitHub CLI, authentication and the remote workflow.

.PARAMETER Debug
    Build the Debug configuration instead of Release.

.PARAMETER Release
    Build the Release configuration (the default).

.PARAMETER Status
    Show the latest GitHub Actions run and its failed steps, if any.

.PARAMETER Download
    Download the artifact from the latest successful run without triggering a build.

.PARAMETER Clean
    Remove the local iOS output directory (dist/ios by default).

.PARAMETER Branch
    Remote Git branch to build. Defaults to the current branch.

.PARAMETER ConfigPath
    Optional path to an ios-build.psd1 file. Relative paths resolve from the project root.

.PARAMETER WorkflowFile
    Override the workflow file name from the config.

.PARAMETER Scheme
    Override the Xcode scheme from the config.

.PARAMETER ArtifactName
    Override the GitHub Actions artifact name from the config.

.PARAMETER IpaFileName
    Override the output IPA file name from the config.

.PARAMETER TimeoutMinutes
    Override the maximum wait time for the remote macOS build.

.EXAMPLE
    .\build-ios.ps1 -Setup

.EXAMPLE
    .\build-ios.ps1 -Release

.EXAMPLE
    .\build-ios.ps1 -Debug -Branch ios-initial-port

.EXAMPLE
    .\build-ios.ps1 -Status

.EXAMPLE
    .\build-ios.ps1 -Download

.EXAMPLE
    .\build-ios.ps1 -Clean
#>
param(
    [switch]$Setup,
    [switch]$Debug,
    [switch]$Release,
    [switch]$Status,
    [switch]$Download,
    [switch]$Clean,
    [string]$Branch = '',
    [string]$ConfigPath = '',
    [string]$WorkflowFile = '',
    [string]$Scheme = '',
    [string]$ArtifactName = '',
    [string]$IpaFileName = '',
    [int]$TimeoutMinutes = 0
)

# Deliberately do not use [CmdletBinding()]: PowerShell reserves -Debug for
# common parameters, and -Debug is part of this script's required interface.
$ErrorActionPreference = 'Stop'
$script:ProjectRoot = $PSScriptRoot
$script:Settings = $null

function Stop-Operation {
    param(
        [Parameter(Mandatory = $true)][string]$Message,
        [string[]]$Hints = @()
    )
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add($Message)
    if ($null -ne $Hints -and $Hints.Count -gt 0) {
        $lines.Add('')
        $lines.Add('建议:')
        foreach ($hint in $Hints) {
            if (-not [string]::IsNullOrWhiteSpace($hint)) {
                $lines.Add('  - ' + $hint)
            }
        }
    }
    throw ($lines -join [Environment]::NewLine)
}

function Write-NativeOutput {
    param(
        [Parameter(Mandatory = $true)]$Result,
        [int]$MaxLines = 20
    )
    $lines = New-Object System.Collections.Generic.List[string]
    if ($null -ne $Result.StdErr) {
        foreach ($line in $Result.StdErr) {
            if (-not [string]::IsNullOrWhiteSpace([string]$line)) {
                $lines.Add(([string]$line).TrimEnd())
            }
        }
    }
    if ($null -ne $Result.StdOut) {
        foreach ($line in $Result.StdOut) {
            if (-not [string]::IsNullOrWhiteSpace([string]$line)) {
                $lines.Add(([string]$line).TrimEnd())
            }
        }
    }
    $selected = @($lines | Select-Object -First $MaxLines)
    return ($selected -join [Environment]::NewLine).Trim()
}

function Test-NetworkFailure {
    param([string]$Text)
    if ([string]::IsNullOrWhiteSpace($Text)) { return $false }
    return $Text -match '(?i)(tls handshake|handshake timeout|i/o timeout|no such host|could not resolve|connection (refused|reset|timed out)|network is unreachable|operation timed out|proxy)'
}

function Get-NetworkHints {
    return @(
        '检查网络、VPN 或代理设置；如果使用代理，设置 HTTPS_PROXY/HTTP_PROXY 后重试。',
        '确认 GitHub 可达：gh api rate_limit。',
        '认证时出现 TLS handshake timeout 通常是网络/代理问题，不是仓库权限问题。'
    )
}

function Start-Stage {
    param(
        [Parameter(Mandatory = $true)][int]$Number,
        [Parameter(Mandatory = $true)][int]$Total,
        [Parameter(Mandatory = $true)][string]$Message
    )
    Write-Host ''
    Write-Host ('[{0}/{1}] {2}' -f $Number, $Total, $Message) -ForegroundColor Cyan
}

function Write-ScriptHeader {
    param([Parameter(Mandatory = $true)][string]$Title)
    Write-Host ''
    Write-Host ('{0} - {1}' -f $script:Settings.ProjectName, $Title) -ForegroundColor Green
    Write-Host ('Project: ' + $script:ProjectRoot)
}

function Get-ToolPath {
    param([Parameter(Mandatory = $true)][string]$Name)
    $command = Get-Command -Name $Name -CommandType Application, ExternalScript -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($null -eq $command) { return $null }
    if (-not [string]::IsNullOrWhiteSpace($command.Source)) { return $command.Source }
    return $command.Path
}

function Get-RequiredToolPath {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string]$DisplayName,
        [Parameter(Mandatory = $true)][string]$InstallHint
    )
    $path = Get-ToolPath -Name $Name
    if (-not $path) {
        Stop-Operation ("找不到 {0} ({1})。" -f $DisplayName, $Name) @(
            $InstallHint,
            '安装后请重新打开终端，再运行本脚本。'
        )
    }
    return $path
}

function Invoke-NativeCapture {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [string[]]$Arguments = @()
    )
    $stdOut = @()
    $stdErr = @()
    $exitCode = 127
    $errorFile = [System.IO.Path]::GetTempFileName()
    $oldErrorAction = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $rawOutput = & $FilePath @Arguments 2> $errorFile
        $exitCode = $LASTEXITCODE
        if ($null -ne $rawOutput) {
            $stdOut = @($rawOutput | ForEach-Object { $_.ToString() })
        }
        if (Test-Path -LiteralPath $errorFile) {
            $stdErr = @(Get-Content -LiteralPath $errorFile -ErrorAction SilentlyContinue |
                ForEach-Object { $_.ToString() })
        }
    } catch {
        $exitCode = 127
        $stdErr = @($_.Exception.Message)
    } finally {
        $ErrorActionPreference = $oldErrorAction
        Remove-Item -LiteralPath $errorFile -Force -ErrorAction SilentlyContinue
    }
    return [pscustomobject]@{
        ExitCode = $exitCode
        StdOut = $stdOut
        StdErr = $stdErr
    }
}

function Invoke-GitCapture {
    param([string[]]$Arguments = @())
    $git = Get-RequiredToolPath -Name 'git' -DisplayName 'Git' `
        -InstallHint '安装 Git for Windows：winget install --id Git.Git -e --source winget，或 https://git-scm.com/download/win 。'
    return Invoke-NativeCapture -FilePath $git -Arguments $Arguments
}

function Invoke-GhCapture {
    param([string[]]$Arguments = @())
    $gh = Get-RequiredToolPath -Name 'gh' -DisplayName 'GitHub CLI' `
        -InstallHint '安装 GitHub CLI：winget install --id GitHub.cli -e --source winget，或 https://cli.github.com/ 。'
    return Invoke-NativeCapture -FilePath $gh -Arguments $Arguments
}

function Get-GitTool {
    $path = Get-RequiredToolPath -Name 'git' -DisplayName 'Git' `
        -InstallHint '安装 Git for Windows：winget install --id Git.Git -e --source winget，或 https://git-scm.com/download/win 。'
    $result = Invoke-NativeCapture -FilePath $path -Arguments @('--version')
    if ($result.ExitCode -ne 0) {
        Stop-Operation '无法运行 git --version。' @(
            '确认 Git 已正确安装，并在新的终端中重试。',
            '运行 git --version 查看详细错误。'
        )
    }
    $versionLine = $result.StdOut | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($versionLine)) { $versionLine = 'git (unknown version)' }
    return [pscustomobject]@{ Path = $path; Version = $versionLine.Trim() }
}

function Get-GhTool {
    $path = Get-RequiredToolPath -Name 'gh' -DisplayName 'GitHub CLI' `
        -InstallHint '安装 GitHub CLI：winget install --id GitHub.cli -e --source winget，或 https://cli.github.com/ 。'
    $result = Invoke-NativeCapture -FilePath $path -Arguments @('--version')
    if ($result.ExitCode -ne 0) {
        Stop-Operation '无法运行 gh --version。' @(
            '确认 GitHub CLI 已正确安装，并在新的终端中重试。',
            '运行 gh --version 查看详细错误。'
        )
    }
    $versionLine = $result.StdOut | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($versionLine)) { $versionLine = 'gh (unknown version)' }
    return [pscustomobject]@{ Path = $path; Version = $versionLine.Trim() }
}

function Assert-GhAuthenticated {
    param([Parameter(Mandatory = $true)][string]$GhPath)
    $result = Invoke-NativeCapture -FilePath $GhPath -Arguments @('auth', 'status')
    if ($result.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $result
        $message = 'GitHub CLI 尚未登录，或登录状态无法验证。'
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            '运行 gh auth login 完成登录。',
            '登录后运行 gh auth status 确认状态。',
            '如果出现 TLS handshake timeout，请检查网络、VPN 和代理。'
        )
        if (Test-NetworkFailure $detail) {
            $hints += Get-NetworkHints
        }
        Stop-Operation $message $hints
    }
    return $result
}

function Get-GhEnvironment {
    $gh = Get-GhTool
    $auth = Assert-GhAuthenticated -GhPath $gh.Path
    return [pscustomobject]@{ Tool = $gh; Auth = $auth }
}

function Get-GitContext {
    param([string]$GitPath = '')
    if ([string]::IsNullOrWhiteSpace($GitPath)) {
        $GitPath = (Get-GitTool).Path
    }

    $inside = Invoke-NativeCapture -FilePath $GitPath -Arguments @('rev-parse', '--is-inside-work-tree')
    $firstLine = $inside.StdOut | Select-Object -First 1
    if ($inside.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace($firstLine) -or $firstLine.Trim() -ne 'true') {
        $detail = Write-NativeOutput -Result $inside
        $message = '当前目录不是 Git 仓库。'
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        Stop-Operation $message @(
            '先克隆仓库，再进入仓库目录运行本脚本。',
            '确认项目根目录存在 .git 目录。'
        )
    }

    $branchResult = Invoke-NativeCapture -FilePath $GitPath -Arguments @('branch', '--show-current')
    $branch = $branchResult.StdOut | Select-Object -First 1
    if ($branchResult.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace($branch)) {
        Stop-Operation '无法确定当前 Git 分支（可能处于 detached HEAD 状态）。' @(
            '使用 git switch <branch> 切换到需要构建的分支。',
            '本脚本不会替你执行 checkout、reset、clean 或 push。'
        )
    }
    $branch = $branch.Trim()

    $headResult = Invoke-NativeCapture -FilePath $GitPath -Arguments @('rev-parse', 'HEAD')
    $head = $headResult.StdOut | Select-Object -First 1
    if ($headResult.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace($head)) {
        Stop-Operation '当前 Git 仓库还没有可构建的提交。' @(
            '先完成至少一次提交并推送到 GitHub。'
        )
    }
    $head = $head.Trim()

    # Use content-level comparisons plus untracked files instead of trusting
    # `git status` alone. On Windows with core.autocrlf=true, replacing CRLF
    # files with identical LF content can make git status report many files as
    # modified even though git diff sees no content change. Those stat-only
    # line-ending differences must not block a build or be staged accidentally.
    $dirtyLines = New-Object System.Collections.Generic.List[string]
    $seenPaths = @{}
    $dirtyChecks = @(
        @{ Arguments = @('diff', '--name-only', '--ignore-submodules=all'); Label = 'git diff' },
        @{ Arguments = @('diff', '--cached', '--name-only', '--ignore-submodules=all'); Label = 'git diff --cached' },
        @{ Arguments = @('ls-files', '--others', '--exclude-standard'); Label = 'git ls-files --others' }
    )
    foreach ($check in $dirtyChecks) {
        $statusResult = Invoke-NativeCapture -FilePath $GitPath -Arguments $check.Arguments
        if ($statusResult.ExitCode -ne 0) {
            $detail = Write-NativeOutput -Result $statusResult
            Stop-Operation ('无法读取工作区变更 (' + $check.Label + ')。' + $(if ($detail) { [Environment]::NewLine + $detail } else { '' })) @(
                '运行 git status 和 git diff 检查仓库是否损坏或被其他进程占用。'
            )
        }
        foreach ($line in @($statusResult.StdOut)) {
            if ([string]::IsNullOrWhiteSpace([string]$line)) { continue }
            $changedPath = ([string]$line).Trim()
            if (-not $seenPaths.ContainsKey($changedPath)) {
                $seenPaths[$changedPath] = $true
                $dirtyLines.Add($changedPath)
            }
        }
    }
    $statusLines = @($dirtyLines)
    return [pscustomobject]@{
        GitPath = $GitPath
        Branch = $branch
        Head = $head
        IsDirty = ($statusLines.Count -gt 0)
        StatusLines = $statusLines
    }
}

function Assert-ValidBranchName {
    param(
        [Parameter(Mandatory = $true)][string]$BranchName,
        [Parameter(Mandatory = $true)][string]$GitPath
    )
    if ([string]::IsNullOrWhiteSpace($BranchName) -or $BranchName.StartsWith('-')) {
        Stop-Operation ("无效的分支名: '{0}'。" -f $BranchName) @(
            '使用 git branch --show-current 查看当前分支名。'
        )
    }
    $result = Invoke-NativeCapture -FilePath $GitPath -Arguments @('check-ref-format', '--branch', $BranchName)
    if ($result.ExitCode -ne 0) {
        Stop-Operation ("Git 不接受分支名 '{0}'。" -f $BranchName) @(
            '使用明确的分支名，不要使用 @{-1} 等分支简写。'
        )
    }
    $normalized = $result.StdOut | Select-Object -First 1
    if (-not [string]::IsNullOrWhiteSpace($normalized) -and $normalized.Trim() -ne $BranchName) {
        Stop-Operation ("请使用明确的分支名，不要使用 '{0}' 这样的分支简写。" -f $BranchName) @(
            '运行 git branch --show-current 查看当前分支。'
        )
    }
    return $BranchName
}

function ConvertFrom-JsonText {
    param(
        [Parameter(Mandatory = $true)][AllowEmptyString()][AllowNull()][string]$Json,
        [Parameter(Mandatory = $true)][string]$ContextText
    )
    if ([string]::IsNullOrWhiteSpace($Json)) {
        Stop-Operation ($ContextText + ' 没有返回 JSON。') @(
            '检查 GitHub CLI 登录状态和网络，然后重试。'
        )
    }
    try {
        return ($Json | ConvertFrom-Json)
    } catch {
        Stop-Operation ($ContextText + ' 返回了无法解析的 JSON。') @(
            '确认 GitHub CLI 版本较新，并检查网络是否被代理或拦截页面。',
            '可运行 gh api rate_limit 验证 GitHub 连通性。'
        )
    }
}

function Get-GitHubRepositoryInfo {
    $result = Invoke-GhCapture -Arguments @(
        'repo', 'view', '--json', 'nameWithOwner,defaultBranchRef,url'
    )
    if ($result.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $result
        $message = '无法通过 gh repo view 获取当前 GitHub 仓库。'
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            '确认当前目录是仓库根目录，并且 remote 指向 GitHub。',
            '运行 gh auth status 检查登录状态。',
            '如果存在多个 remote，可运行 gh repo set-default 选择本仓库。'
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }
    $json = ConvertFrom-JsonText -Json ($result.StdOut -join [Environment]::NewLine) -ContextText 'gh repo view'
    $nameWithOwner = [string]$json.nameWithOwner
    $defaultBranch = ''
    if ($null -ne $json.defaultBranchRef) {
        $defaultBranch = [string]$json.defaultBranchRef.name
    }
    if ([string]::IsNullOrWhiteSpace($nameWithOwner) -or [string]::IsNullOrWhiteSpace($defaultBranch)) {
        Stop-Operation 'gh repo view 没有返回仓库名或默认分支。' @(
            '确认 GitHub CLI 登录的账号有权访问该仓库。'
        )
    }
    return [pscustomobject]@{
        NameWithOwner = $nameWithOwner
        DefaultBranch = $defaultBranch
        Url = [string]$json.url
    }
}

function Get-WorkflowInfo {
    param(
        [Parameter(Mandatory = $true)][string]$Repository,
        [Parameter(Mandatory = $true)][string]$DefaultBranch
    )
    $workflowFile = [string]$script:Settings.WorkflowFile
    $expectedPath = '.github/workflows/' + $workflowFile
    $listResult = Invoke-GhCapture -Arguments @(
        'workflow', 'list', '--repo', $Repository, '--all',
        '--json', 'id,name,path,state', '--limit', '100'
    )
    if ($listResult.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $listResult
        $message = '无法读取 GitHub Actions workflow 列表。'
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            '运行 gh workflow list 查看 GitHub CLI 返回的错误。',
            '确认当前账号有仓库读取权限。'
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }
    $workflowJson = $listResult.StdOut -join [Environment]::NewLine
    $workflows = @()
    if (-not [string]::IsNullOrWhiteSpace($workflowJson)) {
        $workflows = @(ConvertFrom-JsonText -Json $workflowJson -ContextText 'gh workflow list')
    }
    $workflow = $workflows | Where-Object { $_.path -eq $expectedPath } | Select-Object -First 1
    if ($null -eq $workflow) {
        Stop-Operation ("在默认分支 '{0}' 上找不到 workflow: {1}" -f $DefaultBranch, $expectedPath) @(
            'GitHub 只会从仓库默认分支注册 workflow_dispatch 工作流。',
            ("先把 .github/workflows/{0} 合并到默认分支 '{1}'（例如提交 PR 并合并），然后重试。" -f $workflowFile, $DefaultBranch),
            ('检查命令: gh workflow list --repo ' + $Repository + ' --all'),
            '本脚本不会自动提交、推送或合并代码。'
        )
    }
    if ([string]$workflow.state -ne 'active') {
        Stop-Operation ("Workflow '{0}' 当前状态为 '{1}'，不是 active。" -f $expectedPath, $workflow.state) @(
            ('启用: gh workflow enable ' + $workflowFile + ' --repo ' + $Repository),
            '启用后重新运行本脚本。'
        )
    }

    $encodedRef = [uri]::EscapeDataString($DefaultBranch)
    $apiPath = "repos/$Repository/contents/${expectedPath}?ref=$encodedRef"
    $contentResult = Invoke-GhCapture -Arguments @('api', $apiPath, '--jq', '.content // empty')
    if ($contentResult.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $contentResult
        $message = '无法读取默认分支上的 workflow 文件内容。'
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            '确认 workflow 文件在默认分支可读，且 GitHub CLI 有权限。'
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }
    $base64 = (($contentResult.StdOut -join '') -replace '\s', '')
    $workflowText = ''
    try {
        $workflowText = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String($base64))
    } catch {
        Stop-Operation '默认分支 workflow 文件内容无法进行 Base64 解码。' @(
            '确认 GitHub API 返回的是文件内容，而不是错误 JSON。'
        )
    }
    if ($workflowText -notmatch '(?m)^\s*workflow_dispatch\s*:') {
        Stop-Operation ("Workflow '{0}' 在默认分支 '{1}' 上没有 workflow_dispatch 触发器。" -f $expectedPath, $DefaultBranch) @(
            '在 on 下加入 workflow_dispatch:，并确保包含 branch 和 configuration 输入。',
            '合并到默认分支后再重试。'
        )
    }

    return [pscustomobject]@{
        Id = [string]$workflow.id
        Name = [string]$workflow.name
        Path = $expectedPath
        State = [string]$workflow.state
        DefaultBranch = $DefaultBranch
    }
}

function Get-GitHubEnvironment {
    $gh = Get-GhEnvironment
    $repository = Get-GitHubRepositoryInfo
    $workflow = Get-WorkflowInfo -Repository $repository.NameWithOwner -DefaultBranch $repository.DefaultBranch
    return [pscustomobject]@{
        Gh = $gh
        Repository = $repository
        Workflow = $workflow
    }
}

function Get-BuildEnvironment {
    $git = Get-GitTool
    $gitContext = Get-GitContext -GitPath $git.Path
    $github = Get-GitHubEnvironment
    return [pscustomobject]@{
        Git = $git
        GitContext = $gitContext
        Gh = $github.Gh
        Repository = $github.Repository
        Workflow = $github.Workflow
    }
}

function Assert-GitReadyForBuild {
    param(
        [Parameter(Mandatory = $true)]$Context,
        [Parameter(Mandatory = $true)][string]$TargetBranch,
        [Parameter(Mandatory = $true)][string]$Remote
    )
    if ($Context.IsDirty) {
        $sample = @($Context.StatusLines | Select-Object -First 12)
        $message = '本地工作区存在未提交修改或未跟踪文件，已停止远程构建。'
        if ($sample.Count -gt 0) {
            $message += [Environment]::NewLine + ($sample -join [Environment]::NewLine)
        }
        if ($Context.StatusLines.Count -gt $sample.Count) {
            $message += [Environment]::NewLine + ('... 共 {0} 项变更。' -f $Context.StatusLines.Count)
        }
        Stop-Operation $message @(
            '先自行提交修改，或自行 stash/清理后再构建。',
            '本脚本不会执行 git reset --hard、git clean、自动提交或自动推送。',
            '如果 git status 只显示换行符差异，本检查会按 Git 内容差异忽略；不要把这类文件一并提交。'
        )
    }

    $gitPath = [string]$Context.GitPath
    $validatedBranch = Assert-ValidBranchName -BranchName $TargetBranch -GitPath $gitPath

    $lsResult = Invoke-NativeCapture -FilePath $gitPath -Arguments @(
        'ls-remote', '--heads', $Remote, ('refs/heads/' + $validatedBranch)
    )
    if ($lsResult.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $lsResult
        $message = ("无法检查远程分支 '{0}/{1}'。" -f $Remote, $validatedBranch)
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            ('确认 remote 存在: git remote -v'),
            ('尝试: git fetch ' + $Remote + ' ' + $validatedBranch),
            '检查网络和 GitHub 登录状态。'
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }
    $remoteLine = @($lsResult.StdOut | Where-Object { $_ -match '^[0-9a-fA-F]+\s+refs/heads/' } | Select-Object -First 1)
    if ($remoteLine.Count -eq 0) {
        Stop-Operation ("远程分支 '{0}/{1}' 不存在，远端没有这次要编译的代码。" -f $Remote, $validatedBranch) @(
            ('在本地切到该分支并推送: git switch ' + $validatedBranch + '; git push -u ' + $Remote + ' ' + $validatedBranch),
            '本脚本不会自动提交或推送。推送完成后重试。'
        )
    }
    $remoteSha = ($remoteLine[0] -split '\s+')[0]

    if ($validatedBranch -ne $Context.Branch) {
        Write-Host ("注意: 当前本地分支是 '{0}'，本次将构建远程分支 '{1}'。" -f $Context.Branch, $validatedBranch) -ForegroundColor Yellow
        Write-Host '当前工作区仍需保持干净；脚本不会切换或修改你的本地分支。' -ForegroundColor DarkGray
        return [pscustomobject]@{
            TargetBranch = $validatedBranch
            RemoteSha = $remoteSha
            CurrentBranch = $Context.Branch
            Pushed = $true
            ComparedWithHead = $false
            Ahead = 0
            Behind = 0
        }
    }

    $oldPrompt = $env:GIT_TERMINAL_PROMPT
    $env:GIT_TERMINAL_PROMPT = '0'
    try {
        $fetchResult = Invoke-NativeCapture -FilePath $gitPath -Arguments @(
            'fetch', '--quiet', '--no-tags', $Remote, $validatedBranch
        )
    } finally {
        if ($null -eq $oldPrompt) {
            Remove-Item Env:GIT_TERMINAL_PROMPT -ErrorAction SilentlyContinue
        } else {
            $env:GIT_TERMINAL_PROMPT = $oldPrompt
        }
    }
    if ($fetchResult.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $fetchResult
        $message = ("无法获取远程分支 '{0}/{1}' 的最新提交。" -f $Remote, $validatedBranch)
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            ('检查 remote 与网络: git fetch ' + $Remote + ' ' + $validatedBranch),
            '如果仓库是私有的，确认本机 Git 凭据可以访问它。',
            '检查代理/VPN 设置后重试。'
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }

    $fetchedResult = Invoke-NativeCapture -FilePath $gitPath -Arguments @('rev-parse', 'FETCH_HEAD')
    $fetchedSha = $fetchedResult.StdOut | Select-Object -First 1
    if ($fetchedResult.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace($fetchedSha)) {
        Stop-Operation '无法读取 fetch 后的远程提交。' @(
            ('重新运行: git fetch ' + $Remote + ' ' + $validatedBranch)
        )
    }
    $fetchedSha = $fetchedSha.Trim()
    $aheadResult = Invoke-NativeCapture -FilePath $gitPath -Arguments @('rev-list', '--count', ($fetchedSha + '..HEAD'))
    $behindResult = Invoke-NativeCapture -FilePath $gitPath -Arguments @('rev-list', '--count', ('HEAD..' + $fetchedSha))
    if ($aheadResult.ExitCode -ne 0 -or $behindResult.ExitCode -ne 0) {
        Stop-Operation '无法比较本地提交与远程提交。' @(
            '运行 git status 和 git log --oneline --decorate -5 检查仓库状态。'
        )
    }
    $ahead = [int]($aheadResult.StdOut | Select-Object -First 1)
    $behind = [int]($behindResult.StdOut | Select-Object -First 1)

    if ($ahead -gt 0 -and $behind -gt 0) {
        Stop-Operation ("本地分支 '{0}' 与远程分支已分叉（领先 {1} 个提交，落后 {2} 个提交）。" -f $validatedBranch, $ahead, $behind) @(
            '请手动处理分叉（例如 git pull --rebase 或 merge），然后重试。',
            '本脚本不会自动合并、重置或覆盖你的工作。'
        )
    }
    if ($ahead -gt 0) {
        Stop-Operation ("本地分支 '{0}' 有 {1} 个提交尚未推送。" -f $validatedBranch, $ahead) @(
            ('先推送: git push ' + $Remote + ' ' + $validatedBranch),
            '本脚本不会自动提交或推送。'
        )
    }
    if ($behind -gt 0) {
        Stop-Operation ("本地分支 '{0}' 落后远程 {1} 个提交，远程构建会编译不同的代码。" -f $validatedBranch, $behind) @(
            '先同步本地分支（例如 git pull --ff-only），然后重试。',
            '本脚本不会自动 pull、merge 或 reset。'
        )
    }

    return [pscustomobject]@{
        TargetBranch = $validatedBranch
        RemoteSha = $fetchedSha
        CurrentBranch = $Context.Branch
        Pushed = $true
        ComparedWithHead = $true
        Ahead = $ahead
        Behind = $behind
    }
}

function Get-WorkflowRuns {
    param(
        [Parameter(Mandatory = $true)][string]$Repository,
        [int]$Limit = 20,
        [string]$Status = ''
    )
    $ghArgs = @(
        'run', 'list',
        '--repo', $Repository,
        '--workflow', [string]$script:Settings.WorkflowFile,
        '--limit', [string]$Limit,
        '--json', 'databaseId,number,name,displayTitle,status,conclusion,url,headBranch,headSha,createdAt,updatedAt,event'
    )
    if (-not [string]::IsNullOrWhiteSpace($Status)) {
        $ghArgs += @('--status', $Status)
    }
    $result = Invoke-GhCapture -Arguments $ghArgs
    if ($result.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $result
        $message = '无法读取 GitHub Actions 运行记录。'
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            '运行 gh run list 检查 GitHub CLI 返回的错误。'
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }
    $runsJson = $result.StdOut -join [Environment]::NewLine
    if ([string]::IsNullOrWhiteSpace($runsJson)) {
        return @()
    }
    return @(ConvertFrom-JsonText -Json $runsJson -ContextText 'gh run list')
}

function Get-WorkflowRun {
    param(
        [Parameter(Mandatory = $true)][string]$Repository,
        [Parameter(Mandatory = $true)][long]$RunId
    )
    $result = Invoke-GhCapture -Arguments @(
        'run', 'view', [string]$RunId,
        '--repo', $Repository,
        '--json', 'databaseId,number,name,displayTitle,status,conclusion,url,headBranch,headSha,createdAt,updatedAt,event,jobs'
    )
    if ($result.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $result
        $message = ("无法读取运行 {0} 的详细信息。" -f $RunId)
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            ('运行: gh run view ' + $RunId + ' --repo ' + $Repository)
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }
    return ConvertFrom-JsonText -Json ($result.StdOut -join [Environment]::NewLine) -ContextText 'gh run view'
}

function Get-FailedStepSummary {
    param([Parameter(Mandatory = $true)]$Run)
    $failures = New-Object System.Collections.Generic.List[string]
    foreach ($job in @($Run.jobs)) {
        if ($null -eq $job) { continue }
        $jobWasBad = (-not [string]::IsNullOrWhiteSpace([string]$job.conclusion)) -and
            ([string]$job.conclusion -notin @('success', 'skipped'))
        $jobStepFailed = $false
        foreach ($step in @($job.steps)) {
            if ($null -eq $step) { continue }
            $stepConclusion = [string]$step.conclusion
            if (-not [string]::IsNullOrWhiteSpace($stepConclusion) -and
                $stepConclusion -notin @('success', 'skipped')) {
                $failures.Add(('{0} / {1} ({2})' -f $job.name, $step.name, $stepConclusion))
                $jobStepFailed = $true
            }
        }
        if ($jobWasBad -and -not $jobStepFailed) {
            $failures.Add(('{0} ({1})' -f $job.name, $job.conclusion))
        }
    }
    return @($failures)
}

function Get-CleanWatchOutput {
    param([object[]]$Items = @())
    $lines = New-Object System.Collections.Generic.List[string]
    $exitCode = $null
    foreach ($item in @($Items)) {
        if ($null -eq $item) { continue }
        $line = [string]$item
        $line = [regex]::Replace($line, '\x1B\[[0-9;?]*[ -/]*[@-~]', '')
        $line = $line.TrimEnd([char]13)
        if ($line -match '^__IOS_BUILD_WATCH_EXIT__=(\d+)$') {
            $exitCode = [int]$Matches[1]
            continue
        }
        if (-not [string]::IsNullOrWhiteSpace($line)) {
            $lines.Add($line)
        }
    }
    return [pscustomobject]@{ ExitCode = $exitCode; Lines = @($lines) }
}

function Wait-WorkflowRun {
    param(
        [Parameter(Mandatory = $true)][string]$Repository,
        [Parameter(Mandatory = $true)][long]$RunId,
        [Parameter(Mandatory = $true)][string]$GhPath
    )
    $timeoutMinutes = [int]$script:Settings.TimeoutMinutes
    $deadline = (Get-Date).AddMinutes($timeoutMinutes)
    $startedAt = Get-Date
    $job = $null
    $watchExitCode = $null
    $lastHeartbeat = Get-Date

    $job = Start-Job -ScriptBlock {
        param([string]$Gh, [string]$Repo, [string]$Id)
        try {
            & $Gh run watch $Id --repo $Repo --exit-status --interval 10 2>&1
            $code = $LASTEXITCODE
        } catch {
            Write-Output ('ERROR: ' + $_.Exception.Message)
            $code = 1
        }
        Write-Output ('__IOS_BUILD_WATCH_EXIT__=' + $code)
    } -ArgumentList $GhPath, $Repository, ([string]$RunId)

    try {
        while ($true) {
            $finished = Wait-Job -Job $job -Timeout 3
            $chunk = @(Receive-Job -Job $job -ErrorAction SilentlyContinue)
            $parsed = Get-CleanWatchOutput -Items $chunk
            if ($null -ne $parsed.ExitCode) { $watchExitCode = [int]$parsed.ExitCode }
            foreach ($line in @($parsed.Lines)) {
                Write-Host $line
            }
            if ($null -ne $finished -or $job.State -ne 'Running') { break }
            if ((Get-Date) -ge $deadline) {
                $elapsed = [math]::Round(((Get-Date) - $startedAt).TotalSeconds)
                Stop-Operation ("等待 GitHub Actions 构建超时（{0} 分钟，运行 ID {1}）。" -f $timeoutMinutes, $RunId) @(
                    '远程构建可能仍在运行；本脚本只停止本地等待，不会取消远程任务。',
                    ('查看状态: gh run view ' + $RunId + ' --repo ' + $Repository),
                    ('打开页面: https://github.com/' + $Repository + '/actions/runs/' + $RunId)
                )
            }
            if (((Get-Date) - $lastHeartbeat).TotalSeconds -ge 60) {
                $elapsed = [math]::Round(((Get-Date) - $startedAt).TotalSeconds)
                Write-Host ("仍在等待 macOS 构建（运行 {0}，已等待 {1} 秒）..." -f $RunId, $elapsed) -ForegroundColor DarkGray
                $lastHeartbeat = Get-Date
            }
        }
        $tail = @(Receive-Job -Job $job -ErrorAction SilentlyContinue)
        $parsedTail = Get-CleanWatchOutput -Items $tail
        if ($null -ne $parsedTail.ExitCode) { $watchExitCode = [int]$parsedTail.ExitCode }
        foreach ($line in @($parsedTail.Lines)) {
            Write-Host $line
        }
    } finally {
        if ($null -ne $job) {
            if ($job.State -eq 'Running' -or $job.State -eq 'NotStarted') {
                Stop-Job -Job $job -ErrorAction SilentlyContinue
            }
            Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
        }
    }

    $run = Get-WorkflowRun -Repository $Repository -RunId $RunId
    if ([string]$run.status -ne 'completed') {
        $message = ("gh run watch 已结束，但运行 {0} 的状态仍为 '{1}'。" -f $RunId, $run.status)
        if ($null -ne $watchExitCode) {
            $message += ("（gh run watch 退出码：{0}）" -f $watchExitCode)
        }
        Stop-Operation $message @(
            ('查看状态: gh run view ' + $RunId + ' --repo ' + $Repository),
            ('打开页面: ' + [string]$run.url),
            '网络中断时，重新运行本脚本或使用 -Status 继续查看。'
        )
    }

    if ([string]$run.conclusion -ne 'success') {
        $failedSteps = @(Get-FailedStepSummary -Run $run)
        $message = ("GitHub Actions 构建未成功（conclusion: {0}）。" -f $run.conclusion)
        if ($failedSteps.Count -gt 0) {
            $message += [Environment]::NewLine + '未成功的步骤:' + [Environment]::NewLine +
                (($failedSteps | ForEach-Object { '  - ' + $_ }) -join [Environment]::NewLine)
        }
        Stop-Operation $message @(
            ('查看失败日志: gh run view ' + $RunId + ' --repo ' + $Repository + ' --log-failed'),
            ('打开运行页面: ' + [string]$run.url),
            '查看 npm、Capacitor、Xcode 编译、Widget 构建和 IPA 校验步骤中具体失败的位置。',
            '本脚本不会自动重试失败构建。'
        )
    }
    return $run
}

function Invoke-WorkflowDispatch {
    param(
        [Parameter(Mandatory = $true)]$Environment,
        [Parameter(Mandatory = $true)][string]$TargetBranch,
        [Parameter(Mandatory = $true)][string]$Configuration
    )
    $repository = $Environment.Repository.NameWithOwner
    $beforeRuns = @(Get-WorkflowRuns -Repository $repository -Limit 50)
    $knownIds = @{}
    foreach ($existing in $beforeRuns) {
        if ($null -ne $existing.databaseId) {
            $knownIds[[string]$existing.databaseId] = $true
        }
    }

    $dispatchResult = Invoke-GhCapture -Arguments @(
        'workflow', 'run', [string]$script:Settings.WorkflowFile,
        '--repo', $repository,
        '--ref', $Environment.Repository.DefaultBranch,
        '-f', ('branch=' + $TargetBranch),
        '-f', ('configuration=' + $Configuration),
        '-f', ('scheme=' + [string]$script:Settings.Scheme),
        '-f', ('artifact_name=' + [string]$script:Settings.ArtifactName),
        '-f', ('ipa_name=' + [string]$script:Settings.IpaFileName)
    )
    if ($dispatchResult.ExitCode -ne 0) {
        $detail = Write-NativeOutput -Result $dispatchResult
        $message = '无法触发 GitHub Actions workflow。'
        if (-not [string]::IsNullOrWhiteSpace($detail)) {
            $message += [Environment]::NewLine + $detail
        }
        $hints = @(
            ('检查默认分支上的 workflow: gh workflow list --repo ' + $repository + ' --all'),
            '确认 workflow 支持 workflow_dispatch，并包含 branch、configuration 等输入。',
            '确认当前账号有触发 Actions 的权限。',
            '如果默认分支上的 workflow 还是旧版本，先把本分支的 workflow 合并到默认分支。'
        )
        if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
        Stop-Operation $message $hints
    }

    foreach ($line in @($dispatchResult.StdOut)) {
        if (-not [string]::IsNullOrWhiteSpace($line)) {
            Write-Host $line
        }
    }
    $dispatchText = (@($dispatchResult.StdOut) + @($dispatchResult.StdErr)) -join [Environment]::NewLine
    $runId = $null
    $match = [regex]::Match($dispatchText, '/actions/runs/(\d+)')
    if ($match.Success) {
        $runId = [long]$match.Groups[1].Value
    }

    if ($null -eq $runId) {
        Write-Host '等待 GitHub Actions 返回本次运行 ID...' -ForegroundColor DarkGray
        $lookupDeadline = (Get-Date).AddSeconds(120)
        $lastLookupError = ''
        while ((Get-Date) -lt $lookupDeadline) {
            try {
                $runs = @(Get-WorkflowRuns -Repository $repository -Limit 50)
                $newRuns = @($runs | Where-Object { -not $knownIds.ContainsKey([string]$_.databaseId) })
                if ($newRuns.Count -gt 0) {
                    $latest = $newRuns | Sort-Object { [long]$_.databaseId } -Descending | Select-Object -First 1
                    $runId = [long]$latest.databaseId
                    break
                }
            } catch {
                $lastLookupError = $_.Exception.Message
            }
            Start-Sleep -Seconds 3
        }
        if ($null -eq $runId) {
            $message = '无法确认刚刚触发的 GitHub Actions 运行 ID。'
            if (-not [string]::IsNullOrWhiteSpace($lastLookupError)) {
                $message += [Environment]::NewLine + $lastLookupError
            }
            Stop-Operation $message @(
                ('打开 Actions 页面检查是否已经启动: https://github.com/' + $repository + '/actions'),
                ('运行: gh run list --repo ' + $repository + ' --workflow ' + [string]$script:Settings.WorkflowFile),
                '确认网络正常后，使用 -Status 或 -Download 查看/下载最新结果。'
            )
        }
    }

    Write-Host ("运行 ID: {0}" -f $runId) -ForegroundColor DarkGray
    Write-Host ("分支: {0}  配置: {1}  Scheme: {2}" -f $TargetBranch, $Configuration, $script:Settings.Scheme) -ForegroundColor DarkGray
    return $runId
}

function Test-IpaStructure {
    param(
        [Parameter(Mandatory = $true)][string]$IpaPath,
        [Parameter(Mandatory = $true)][string]$AppBundleName
    )
    if (-not (Test-Path -LiteralPath $IpaPath)) {
        Stop-Operation ("IPA 文件不存在: {0}" -f $IpaPath)
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction SilentlyContinue
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($IpaPath)
    } catch {
        Stop-Operation '下载到的 IPA 不是可读取的 ZIP 文件。' @(
            '重新执行构建或下载。',
            '检查 GitHub Artifact 是否完整。'
        )
    }
    try {
        $entries = @($zip.Entries | ForEach-Object { $_.FullName.Replace('\', '/') })
    } finally {
        $zip.Dispose()
    }

    $required = @("Payload/$AppBundleName/Info.plist")
    $widgetName = [string]$script:Settings.WidgetExtensionName
    if (-not [string]::IsNullOrWhiteSpace($widgetName)) {
        $required += "Payload/$AppBundleName/PlugIns/$widgetName/Info.plist"
    }
    $missing = @($required | Where-Object { $entries -notcontains $_ })
    return [pscustomobject]@{
        Valid = ($missing.Count -eq 0)
        Missing = $missing
        EntryCount = $entries.Count
    }
}

function Install-RunArtifact {
    param(
        [Parameter(Mandatory = $true)][string]$Repository,
        [Parameter(Mandatory = $true)][long]$RunId
    )
    $artifactName = [string]$script:Settings.ArtifactName
    $ipaName = [string]$script:Settings.IpaFileName
    $appBundleName = [string]$script:Settings.AppBundleName
    $widgetName = [string]$script:Settings.WidgetExtensionName
    $outputDirectory = Get-ProjectChildPath -RelativePath ([string]$script:Settings.OutputDirectory) -Description 'OutputDirectory'

    $tempRoot = Join-Path ([System.IO.Path]::GetTempPath()) ('ios-build-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $tempRoot -Force | Out-Null
    try {
        Write-Host ("Downloading artifact '{0}' from run {1}..." -f $artifactName, $RunId) -ForegroundColor DarkGray
        $downloadResult = Invoke-GhCapture -Arguments @(
            'run', 'download', [string]$RunId,
            '--repo', $Repository,
            '--name', $artifactName,
            '--dir', $tempRoot
        )
        if ($downloadResult.ExitCode -ne 0) {
            $detail = Write-NativeOutput -Result $downloadResult
            $message = ("无法下载运行 {0} 的 Artifact '{1}'。" -f $RunId, $artifactName)
            if (-not [string]::IsNullOrWhiteSpace($detail)) {
                $message += [Environment]::NewLine + $detail
            }
            $hints = @(
                'Artifact 可能已过期、已被删除，或该运行没有成功上传 IPA。',
                ('打开运行页面确认: https://github.com/' + $Repository + '/actions/runs/' + $RunId),
                '重新运行 .\build-ios.ps1 -Release 生成新的 IPA。'
            )
            if (Test-NetworkFailure $detail) { $hints += Get-NetworkHints }
            Stop-Operation $message $hints
        }

        $candidates = @(Get-ChildItem -LiteralPath $tempRoot -Recurse -File -Filter '*.ipa')
        if ($candidates.Count -eq 0) {
            Stop-Operation ("Artifact '{0}' 中找不到 .ipa 文件。" -f $artifactName) @(
                '检查 Actions 构建日志中的 IPA 打包和上传步骤。',
                '重新触发一次构建。'
            )
        }
        $preferred = @($candidates | Where-Object { $_.Name -eq $ipaName } | Select-Object -First 1)
        if ($preferred.Count -eq 1) {
            $sourceIpa = $preferred[0].FullName
        } elseif ($candidates.Count -eq 1) {
            $sourceIpa = $candidates[0].FullName
        } else {
            $names = @($candidates | ForEach-Object { $_.FullName.Substring($tempRoot.Length).TrimStart('\', '/') })
            Stop-Operation ("Artifact '{0}' 中包含多个 IPA，无法唯一确定要下载的文件。" -f $artifactName) @(
                ('候选项: ' + ($names -join ', ')),
                '检查是否有旧的 Artifact 被错误上传到同一次运行。'
            )
        }

        $structure = Test-IpaStructure -IpaPath $sourceIpa -AppBundleName $appBundleName
        if (-not $structure.Valid) {
            Stop-Operation ("IPA ZIP 结构校验失败，缺少: {0}" -f ($structure.Missing -join ', ')) @(
                ("App 必须位于 Payload/{0}/。" -f $appBundleName),
                ("Widget 必须位于 Payload/{0}/PlugIns/{1}/。" -f $appBundleName, $widgetName),
                '这说明远端构建或打包不完整；请检查 Actions 的 IPA 校验步骤和日志。'
            )
        }
        Write-Host ("Verified IPA ZIP structure: Payload/{0}/ and Widget PlugIns/{1}/." -f $appBundleName, $widgetName) -ForegroundColor DarkGray

        New-Item -ItemType Directory -Path $outputDirectory -Force | Out-Null
        $destination = Join-Path $outputDirectory $ipaName
        Copy-Item -LiteralPath $sourceIpa -Destination $destination -Force
        $item = Get-Item -LiteralPath $destination
        $sha256 = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash.ToLowerInvariant()
        return [pscustomobject]@{
            Path = $destination
            Sha256 = $sha256
            SizeBytes = $item.Length
            RunId = $RunId
        }
    } finally {
        Remove-Item -LiteralPath $tempRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}

function Write-IpaResult {
    param(
        [Parameter(Mandatory = $true)]$Result,
        [Parameter(Mandatory = $true)][string]$Heading
    )
    $relative = [System.IO.Path]::GetRelativePath($script:ProjectRoot, [string]$Result.Path)
    $relative = $relative.Replace('\', '/')
    Write-Host ''
    Write-Host $Heading -ForegroundColor Green
    Write-Host ''
    Write-Host 'Output:'
    Write-Host $relative -ForegroundColor Green
    Write-Host ''
    Write-Host ("SHA-256: {0}" -f $Result.Sha256) -ForegroundColor DarkGray
    Write-Host ("Size: {0:N2} MB" -f ([double]$Result.SizeBytes / 1MB)) -ForegroundColor DarkGray
    if (-not [string]::IsNullOrWhiteSpace([string]$script:Settings.WidgetExtensionName)) {
        Write-Host ("Widget: verified at Payload/{0}/PlugIns/{1}/" -f $script:Settings.AppBundleName, $script:Settings.WidgetExtensionName) -ForegroundColor DarkGray
    }
    Write-Host ''
    Write-Host 'This IPA is unsigned. It cannot be installed directly; sign it for personal use or sideloading first.' -ForegroundColor Yellow
}

function Get-ProjectChildPath {
    param(
        [Parameter(Mandatory = $true)][string]$RelativePath,
        [Parameter(Mandatory = $true)][string]$Description
    )
    if ([string]::IsNullOrWhiteSpace($RelativePath)) {
        Stop-Operation ("{0} 不能为空。" -f $Description)
    }
    if ([System.IO.Path]::IsPathRooted($RelativePath)) {
        Stop-Operation ("{0} 必须是项目内的相对路径，当前为: {1}" -f $Description, $RelativePath) @(
            '在 ios-build.psd1 中把 OutputDirectory 改为 dist/ios 这样的相对路径。'
        )
    }
    $root = [System.IO.Path]::GetFullPath($script:ProjectRoot)
    $separator = [string][System.IO.Path]::DirectorySeparatorChar
    $rootWithSeparator = $root
    if (-not $rootWithSeparator.EndsWith($separator)) {
        $rootWithSeparator += $separator
    }
    $full = [System.IO.Path]::GetFullPath((Join-Path $root $RelativePath))
    if (-not $full.StartsWith($rootWithSeparator, [System.StringComparison]::OrdinalIgnoreCase)) {
        Stop-Operation ("{0} 解析后不在项目目录内: {1}" -f $Description, $full) @(
            '拒绝读写项目目录之外的文件。'
        )
    }
    return $full
}

function Initialize-BuildSettings {
    $configFile = Join-Path $script:ProjectRoot 'ios-build.psd1'
    if (-not [string]::IsNullOrWhiteSpace($ConfigPath)) {
        if ([System.IO.Path]::IsPathRooted($ConfigPath)) {
            $configFile = $ConfigPath
        } else {
            $configFile = Join-Path $script:ProjectRoot $ConfigPath
        }
    }
    if (-not (Test-Path -LiteralPath $configFile)) {
        Stop-Operation ("找不到配置文件: {0}" -f $configFile) @(
            '确认 ios-build.psd1 存在，或在 -ConfigPath 中指定正确路径。'
        )
    }
    try {
        $loaded = Import-PowerShellDataFile -LiteralPath $configFile
    } catch {
        Stop-Operation ("无法读取配置文件 {0}: {1}" -f $configFile, $_.Exception.Message) @(
            '确认 ios-build.psd1 是合法的 PowerShell 数据文件（@{} 哈希表）。'
        )
    }
    $settings = [ordered]@{}
    foreach ($key in $loaded.Keys) {
        $settings[$key] = $loaded[$key]
    }

    if (-not [string]::IsNullOrWhiteSpace($WorkflowFile)) { $settings['WorkflowFile'] = $WorkflowFile.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($Scheme)) { $settings['Scheme'] = $Scheme.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($ArtifactName)) { $settings['ArtifactName'] = $ArtifactName.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($IpaFileName)) { $settings['IpaFileName'] = $IpaFileName.Trim() }
    if ($TimeoutMinutes -gt 0) { $settings['TimeoutMinutes'] = $TimeoutMinutes }

    $defaults = @{
        ProjectName = 'iOS project'
        DebugConfiguration = 'Debug'
        ReleaseConfiguration = 'Release'
        OutputDirectory = 'dist/ios'
        Remote = 'origin'
        TimeoutMinutes = 90
    }
    foreach ($key in $defaults.Keys) {
        if (-not $settings.Contains($key) -or [string]::IsNullOrWhiteSpace([string]$settings[$key])) {
            $settings[$key] = $defaults[$key]
        }
    }

    $requiredKeys = @('WorkflowFile', 'Scheme', 'ArtifactName', 'IpaFileName', 'AppBundleName')
    foreach ($key in $requiredKeys) {
        if (-not $settings.Contains($key) -or [string]::IsNullOrWhiteSpace([string]$settings[$key])) {
            Stop-Operation ("配置缺少必填项: {0}" -f $key) @(
                '在 ios-build.psd1 中补齐该项目专属配置。'
            )
        }
    }
    if (([string]$settings['WorkflowFile']) -match '[\\/]') {
        Stop-Operation 'WorkflowFile 只能是 .github/workflows 下的文件名，不能包含路径。'
    }
    if (([string]$settings['Scheme']) -notmatch '^[A-Za-z0-9._-]+$') {
        Stop-Operation ("Scheme 名称不合法: {0}" -f $settings['Scheme'])
    }
    if (([string]$settings['ArtifactName']) -notmatch '^[A-Za-z0-9._-]+$') {
        Stop-Operation ("ArtifactName 不合法: {0}" -f $settings['ArtifactName'])
    }
    if (([string]$settings['IpaFileName']) -notmatch '^[A-Za-z0-9._-]+\.ipa$') {
        Stop-Operation ("IpaFileName 必须是不含路径的 .ipa 文件名: {0}" -f $settings['IpaFileName'])
    }
    if (([string]$settings['AppBundleName']) -notmatch '^[A-Za-z0-9._-]+$') {
        Stop-Operation ("AppBundleName 不合法: {0}" -f $settings['AppBundleName'])
    }
    $widgetName = [string]$settings['WidgetExtensionName']
    if (-not [string]::IsNullOrWhiteSpace($widgetName) -and $widgetName -notmatch '^[A-Za-z0-9._-]+$') {
        Stop-Operation ("WidgetExtensionName 不合法: {0}" -f $widgetName)
    }
    if (([string]$settings['Remote']).StartsWith('-')) {
        Stop-Operation ("Remote 名称不合法: {0}" -f $settings['Remote'])
    }
    try {
        $timeout = [int]$settings['TimeoutMinutes']
    } catch {
        Stop-Operation ("TimeoutMinutes 必须是整数: {0}" -f $settings['TimeoutMinutes'])
    }
    if ($timeout -lt 1 -or $timeout -gt 1440) {
        Stop-Operation ("TimeoutMinutes 必须在 1 到 1440 之间: {0}" -f $timeout)
    }
    $settings['TimeoutMinutes'] = $timeout

    # Validate OutputDirectory early, while still reporting a useful config error.
    $null = Get-ProjectChildPath -RelativePath ([string]$settings['OutputDirectory']) -Description 'OutputDirectory'
    $settings['ConfigFilePath'] = [System.IO.Path]::GetFullPath($configFile)
    $script:Settings = $settings
}

function Write-ToolInfo {
    param(
        [Parameter(Mandatory = $true)]$GitTool,
        [Parameter(Mandatory = $true)]$GhTool
    )
    Write-Host ("PowerShell: {0}" -f $PSVersionTable.PSVersion.ToString()) -ForegroundColor DarkGray
    Write-Host ("Git: {0}" -f $GitTool.Version) -ForegroundColor DarkGray
    Write-Host ("GitHub CLI: {0}" -f $GhTool.Version) -ForegroundColor DarkGray
}

function Invoke-Setup {
    $total = 3

    Start-Stage -Number 1 -Total $total -Message 'Checking PowerShell, Git and GitHub CLI'
    if ($PSVersionTable.PSVersion.Major -lt 7) {
        Stop-Operation '需要 PowerShell 7 或更高版本。' @(
            '安装 PowerShell 7：winget install --id Microsoft.PowerShell -e --source winget。',
            '使用 pwsh 重新运行本脚本。'
        )
    }
    $gitTool = Get-GitTool
    $ghTool = Get-GhTool
    Write-ToolInfo -GitTool $gitTool -GhTool $ghTool

    Start-Stage -Number 2 -Total $total -Message 'Checking GitHub CLI authentication'
    $auth = Assert-GhAuthenticated -GhPath $ghTool.Path
    $authDetail = Write-NativeOutput -Result $auth -MaxLines 12
    if (-not [string]::IsNullOrWhiteSpace($authDetail)) {
        Write-Host $authDetail -ForegroundColor DarkGray
    }

    Start-Stage -Number 3 -Total $total -Message 'Checking Git repository and remote workflow'
    $gitContext = Get-GitContext -GitPath $gitTool.Path
    $repository = Get-GitHubRepositoryInfo
    $workflow = Get-WorkflowInfo -Repository $repository.NameWithOwner -DefaultBranch $repository.DefaultBranch
    Write-Host ("Current branch: {0}" -f $gitContext.Branch) -ForegroundColor DarkGray
    Write-Host ("Repository: {0}" -f $repository.NameWithOwner) -ForegroundColor DarkGray
    Write-Host ("Default branch: {0}" -f $repository.DefaultBranch) -ForegroundColor DarkGray
    Write-Host ("Workflow: {0} ({1})" -f $workflow.Path, $workflow.State) -ForegroundColor DarkGray
    if ($gitContext.IsDirty) {
        Write-Host 'WARNING: 工作区有未提交修改；构建前必须先提交或 stash。' -ForegroundColor Yellow
    }

    Write-Host ''
    Write-Host 'Setup checks passed.' -ForegroundColor Green
    Write-Host 'Next: .\build-ios.ps1 -Release' -ForegroundColor Cyan
}

function Show-RunSummary {
    param([Parameter(Mandatory = $true)]$Run)
    Write-Host ''
    Write-Host ("Run: #{0} (ID {1})" -f $Run.number, $Run.databaseId) -ForegroundColor Cyan
    Write-Host ("Title: {0}" -f $Run.displayTitle)
    Write-Host ("Status: {0} / {1}" -f $Run.status, $Run.conclusion)
    Write-Host ("Commit: {0}" -f $Run.headSha)
    Write-Host ("URL: {0}" -f $Run.url) -ForegroundColor DarkGray
    foreach ($job in @($Run.jobs)) {
        if ($null -eq $job) { continue }
        $jobState = if ([string]::IsNullOrWhiteSpace([string]$job.conclusion)) { $job.status } else { $job.conclusion }
        Write-Host ("  Job: {0} [{1}]" -f $job.name, $jobState)
        foreach ($step in @($job.steps)) {
            if ($null -eq $step) { continue }
            $stepConclusion = [string]$step.conclusion
            if (-not [string]::IsNullOrWhiteSpace($stepConclusion) -and
                $stepConclusion -notin @('success', 'skipped')) {
                Write-Host ("    - {0} [{1}]" -f $step.name, $stepConclusion) -ForegroundColor Yellow
            }
        }
    }
}

function Invoke-Status {
    $environment = Get-GitHubEnvironment
    $repository = $environment.Repository.NameWithOwner
    $runs = @(Get-WorkflowRuns -Repository $repository -Limit 1)
    if ($runs.Count -eq 0) {
        Write-Host ''
        Write-Host '还没有 GitHub Actions 构建记录。' -ForegroundColor Yellow
        Write-Host '运行 .\build-ios.ps1 -Release 触发一次构建。' -ForegroundColor DarkGray
        return
    }
    $run = Get-WorkflowRun -Repository $repository -RunId ([long]$runs[0].databaseId)
    Show-RunSummary -Run $run
    if ([string]$run.conclusion -ne 'success' -and [string]$run.status -eq 'completed') {
        Write-Host ''
        Write-Host ('查看失败日志: gh run view {0} --repo {1} --log-failed' -f $run.databaseId, $repository) -ForegroundColor DarkGray
    }
}

function Invoke-Download {
    $environment = Get-GitHubEnvironment
    $repository = $environment.Repository.NameWithOwner
    $runs = @(Get-WorkflowRuns -Repository $repository -Status 'success' -Limit 1)
    if ($runs.Count -eq 0) {
        Stop-Operation '没有成功的 GitHub Actions 构建可供下载。' @(
            '先运行 .\build-ios.ps1 -Release 触发构建。',
            ('查看记录: gh run list --repo ' + $repository + ' --workflow ' + [string]$script:Settings.WorkflowFile)
        )
    }
    $run = $runs[0]
    Write-Host ("Latest successful run: #{0} (ID {1})" -f $run.number, $run.databaseId) -ForegroundColor DarkGray
    Write-Host ("URL: {0}" -f $run.url) -ForegroundColor DarkGray
    $artifact = Install-RunArtifact -Repository $repository -RunId ([long]$run.databaseId)
    Write-IpaResult -Result $artifact -Heading 'Download succeeded!'
}

function Invoke-Clean {
    $outputDirectory = Get-ProjectChildPath -RelativePath ([string]$script:Settings.OutputDirectory) -Description 'OutputDirectory'
    if (-not (Test-Path -LiteralPath $outputDirectory)) {
        Write-Host ''
        Write-Host ("Nothing to clean: {0} does not exist." -f $outputDirectory) -ForegroundColor DarkGray
        return
    }
    try {
        Remove-Item -LiteralPath $outputDirectory -Recurse -Force -ErrorAction Stop
    } catch {
        Stop-Operation ("无法清理目录 {0}: {1}" -f $outputDirectory, $_.Exception.Message) @(
            '关闭可能占用该目录中文件的程序，然后重试。',
            '确认不需要保留其中的文件后再手动删除。'
        )
    }
    Write-Host ''
    Write-Host ("Removed local iOS output directory: {0}" -f $outputDirectory) -ForegroundColor Green
}

function Invoke-Build {
    $total = 5
    $configuration = if ($Debug) { [string]$script:Settings.DebugConfiguration } else { [string]$script:Settings.ReleaseConfiguration }

    Start-Stage -Number 1 -Total $total -Message 'Checking local environment...'
    $environment = Get-BuildEnvironment
    Write-ToolInfo -GitTool $environment.Git -GhTool $environment.Gh.Tool
    Write-Host ("Repository: {0}" -f $environment.Repository.NameWithOwner) -ForegroundColor DarkGray
    Write-Host ("Workflow: {0} on default branch {1}" -f $environment.Workflow.Path, $environment.Repository.DefaultBranch) -ForegroundColor DarkGray
    Write-Host ("Target configuration: {0}   Scheme: {1}" -f $configuration, $script:Settings.Scheme) -ForegroundColor DarkGray

    Start-Stage -Number 2 -Total $total -Message 'Checking Git status...'
    $targetBranch = if (-not [string]::IsNullOrWhiteSpace($Branch)) { $Branch.Trim() } else { $environment.GitContext.Branch }
    $gitState = Assert-GitReadyForBuild -Context $environment.GitContext -TargetBranch $targetBranch -Remote ([string]$script:Settings.Remote)
    Write-Host ("Current branch: {0}" -f $environment.GitContext.Branch) -ForegroundColor DarkGray
    Write-Host ("Target branch: {0} @ {1}" -f $gitState.TargetBranch, $gitState.RemoteSha) -ForegroundColor DarkGray
    if ($gitState.ComparedWithHead) {
        Write-Host 'Git checks passed: clean worktree, branch exists on remote, local commits are pushed.' -ForegroundColor DarkGray
    } else {
        Write-Host 'Target branch exists on remote. Current clean worktree verified; target branch is not the checked-out branch.' -ForegroundColor DarkGray
    }

    Start-Stage -Number 3 -Total $total -Message 'Dispatching GitHub Actions...'
    $runId = Invoke-WorkflowDispatch -Environment $environment -TargetBranch $gitState.TargetBranch -Configuration $configuration

    Start-Stage -Number 4 -Total $total -Message 'Waiting for macOS build...'
    Write-Host 'Ctrl+C 只停止本地等待，不会取消 GitHub Actions 上的远程构建。' -ForegroundColor DarkGray
    $run = Wait-WorkflowRun -Repository $environment.Repository.NameWithOwner -RunId $runId -GhPath $environment.Gh.Tool.Path
    Write-Host ("GitHub Actions conclusion: {0}" -f $run.conclusion) -ForegroundColor Green

    Start-Stage -Number 5 -Total $total -Message 'Downloading IPA...'
    $artifact = Install-RunArtifact -Repository $environment.Repository.NameWithOwner -RunId $runId
    Write-IpaResult -Result $artifact -Heading 'Build succeeded!'
}

function Get-RequestedAction {
    $actions = New-Object System.Collections.Generic.List[string]
    if ($Setup) { $actions.Add('Setup') }
    if ($Status) { $actions.Add('Status') }
    if ($Download) { $actions.Add('Download') }
    if ($Clean) { $actions.Add('Clean') }

    if ($actions.Count -gt 1) {
        Stop-Operation ('参数冲突: 一次只能使用一个动作参数，当前为 ' + ($actions -join ', ') + '。') @(
            '-Setup、-Status、-Download、-Clean 是互斥动作。',
            '构建时不要带这些动作参数；默认就是 Release 构建。'
        )
    }
    $action = if ($actions.Count -eq 1) { $actions[0] } else { 'Build' }

    if ($action -ne 'Build') {
        if ($Debug -or $Release) {
            Stop-Operation ('-Debug/-Release 只能用于构建，不能与 -{0} 同时使用。' -f $action) @(
                '构建：.\build-ios.ps1 -Release 或 .\build-ios.ps1 -Debug。',
                '查看状态或下载：.\build-ios.ps1 -Status / -Download。'
            )
        }
        if (-not [string]::IsNullOrWhiteSpace($Branch)) {
            Stop-Operation ('-Branch 只能用于构建，不能与 -{0} 同时使用。' -f $action) @(
                '去掉 -Branch，直接运行查看/下载动作。',
                '需要构建其他分支时，从本地对应分支运行: .\build-ios.ps1 -Release -Branch <branch>。'
            )
        }
    }
    if ($Debug -and $Release) {
        Stop-Operation '-Debug 和 -Release 不能同时使用。' @(
            '默认是 Release；显式构建 Debug 时只使用 -Debug。'
        )
    }
    return $action
}

function Invoke-BuildMain {
    $action = Get-RequestedAction
    $title = switch ($action) {
        'Setup' { 'iOS build setup' }
        'Status' { 'iOS build status' }
        'Download' { 'iOS artifact download' }
        'Clean' { 'iOS artifact cleanup' }
        default { 'iOS unsigned build' }
    }
    Write-ScriptHeader -Title $title

    $pushed = $false
    try {
        Push-Location -LiteralPath $script:ProjectRoot
        $pushed = $true
        switch ($action) {
            'Setup' { Invoke-Setup }
            'Status' { Invoke-Status }
            'Download' { Invoke-Download }
            'Clean' { Invoke-Clean }
            default { Invoke-Build }
        }
    } finally {
        if ($pushed) { Pop-Location }
    }
}

try {
    Initialize-BuildSettings
    if ($env:IOS_BUILD_TEST -eq '1') {
        return
    }
    Invoke-BuildMain
} catch {
    Write-Host ''
    Write-Host ('ERROR: ' + $_.Exception.Message) -ForegroundColor Red
    if ($env:IOS_BUILD_TEST -eq '1') {
        throw
    }
    exit 1
}
