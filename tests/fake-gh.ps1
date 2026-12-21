#requires -Version 7.0
<#
A small local stand-in for the GitHub CLI used only by tests/Test-BuildIos.ps1.
It never talks to GitHub. The scenario and state directory are supplied via
FAKE_GH_STATE and the other FAKE_GH_* environment variables.
#>
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$GhArgs = @()
)

$ErrorActionPreference = 'Stop'
$stateDirectory = $env:FAKE_GH_STATE
if ([string]::IsNullOrWhiteSpace($stateDirectory)) {
    [Console]::Error.WriteLine('FAKE_GH_STATE is not set.')
    exit 90
}
$stateDirectory = [System.IO.Path]::GetFullPath($stateDirectory)
New-Item -ItemType Directory -Path $stateDirectory -Force | Out-Null
try {
    Add-Content -LiteralPath (Join-Path $stateDirectory 'gh-calls.log') -Value ($GhArgs -join '|') -Encoding utf8
} catch {
    # Logging must never interfere with the simulated CLI.
}

$repo = if ([string]::IsNullOrWhiteSpace($env:FAKE_GH_REPO)) { 'HanafudaStore/ClassUp_iOS' } else { $env:FAKE_GH_REPO }
$runId = if ([string]::IsNullOrWhiteSpace($env:FAKE_GH_RUN_ID)) { '4242' } else { $env:FAKE_GH_RUN_ID }
$conclusion = if ([string]::IsNullOrWhiteSpace($env:FAKE_GH_RUN_CONCLUSION)) { 'success' } else { $env:FAKE_GH_RUN_CONCLUSION }
$first = if ($GhArgs.Count -gt 0) { $GhArgs[0] } else { '' }
$second = if ($GhArgs.Count -gt 1) { $GhArgs[1] } else { '' }
$joined = $GhArgs -join ' '

if ($first -eq '--version') {
    Write-Output 'gh version 2.108.0 (fake test double)'
    exit 0
}
if ($first -eq 'auth' -and $second -eq 'status') {
    if ($env:FAKE_GH_AUTH_FAIL -eq '1') {
        [Console]::Error.WriteLine('You are not logged into any GitHub hosts.')
        exit 1
    }
    Write-Output 'github.com: authenticated (fake)'
    exit 0
}
if ($first -eq 'repo' -and $second -eq 'view') {
    Write-Output ('{"nameWithOwner":"' + $repo + '","defaultBranchRef":{"name":"main"},"url":"https://github.com/' + $repo + '"}')
    exit 0
}
if ($first -eq 'workflow' -and $second -eq 'list') {
    if ($env:FAKE_GH_MISSING_WORKFLOW -eq '1') {
        # GitHub CLI prints nothing (not even "[]") when the default branch has
        # no registered workflows. This reproduces the real failure mode.
        exit 0
    }
    $workflow = [ordered]@{
        id = '123'
        name = 'Build iOS IPA'
        path = '.github/workflows/build-ios-ipa.yml'
        state = if ($env:FAKE_GH_WORKFLOW_DISABLED -eq '1') { 'disabled_manually' } else { 'active' }
    }
    Write-Output (ConvertTo-Json -InputObject @($workflow) -AsArray -Depth 5)
    exit 0
}
if ($first -eq 'api') {
    $workflowText = @'
on:
  workflow_dispatch:
    inputs:
      branch:
        type: string
      configuration:
        type: string
'@
    Write-Output ([Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($workflowText)))
    exit 0
}
if ($first -eq 'workflow' -and $second -eq 'run') {
    Set-Content -LiteralPath (Join-Path $stateDirectory 'dispatched') -Value '1' -Encoding ascii
    if ($env:FAKE_GH_DISPATCH_NO_URL -ne '1') {
        Write-Output ('https://github.com/' + $repo + '/actions/runs/' + $runId)
    }
    exit 0
}
if ($first -eq 'run' -and $second -eq 'list') {
    $dispatched = Test-Path -LiteralPath (Join-Path $stateDirectory 'dispatched')
    if (-not $dispatched) {
        Write-Output '[]'
        exit 0
    }
    $run = [ordered]@{
        databaseId = [long]$runId
        number = 7
        name = 'Build iOS IPA'
        displayTitle = 'Build iOS IPA (Release) - ios-initial-port'
        status = 'completed'
        conclusion = $conclusion
        url = ('https://github.com/' + $repo + '/actions/runs/' + $runId)
        headBranch = 'main'
        headSha = '1111111111111111111111111111111111111111'
        createdAt = '2026-12-20T12:00:00Z'
        updatedAt = '2026-12-20T12:01:00Z'
        event = 'workflow_dispatch'
    }
    Write-Output (ConvertTo-Json -InputObject @($run) -AsArray -Depth 5)
    exit 0
}
if ($first -eq 'run' -and $second -eq 'watch') {
    Write-Output ('FAKE: watching run ' + $runId)
    Start-Sleep -Milliseconds 200
    if ($conclusion -ne 'success') { exit 1 }
    exit 0
}
if ($first -eq 'run' -and $second -eq 'view') {
    $job = [ordered]@{
        databaseId = 1
        name = 'macOS unsigned build'
        status = 'completed'
        conclusion = $conclusion
        steps = @(
            [ordered]@{ number = 1; name = 'Build Widget Extension'; status = 'completed'; conclusion = 'success' },
            [ordered]@{ number = 2; name = 'Build iOS App with embedded Widget'; status = 'completed'; conclusion = if ($conclusion -eq 'success') { 'success' } else { 'failure' } }
        )
    }
    $detail = [ordered]@{
        databaseId = [long]$runId
        number = 7
        name = 'Build iOS IPA'
        displayTitle = 'Build iOS IPA (Release) - ios-initial-port'
        status = 'completed'
        conclusion = $conclusion
        url = ('https://github.com/' + $repo + '/actions/runs/' + $runId)
        headBranch = 'main'
        headSha = '1111111111111111111111111111111111111111'
        createdAt = '2026-12-20T12:00:00Z'
        updatedAt = '2026-12-20T12:01:00Z'
        event = 'workflow_dispatch'
        jobs = @($job)
    }
    Write-Output (ConvertTo-Json -InputObject $detail -Depth 8)
    exit 0
}
if ($first -eq 'run' -and $second -eq 'download') {
    if ($env:FAKE_GH_DOWNLOAD_FAIL -eq '1') {
        [Console]::Error.WriteLine('no valid artifacts found to download')
        exit 1
    }
    $directory = $null
    $artifactName = $null
    for ($i = 0; $i -lt $GhArgs.Count; $i++) {
        if ($GhArgs[$i] -eq '--dir' -and ($i + 1) -lt $GhArgs.Count) { $directory = $GhArgs[$i + 1] }
        if ($GhArgs[$i] -eq '--name' -and ($i + 1) -lt $GhArgs.Count) { $artifactName = $GhArgs[$i + 1] }
    }
    if ([string]::IsNullOrWhiteSpace($directory)) {
        [Console]::Error.WriteLine('fake gh: --dir is required')
        exit 2
    }
    $ipaName = if ([string]::IsNullOrWhiteSpace($env:FAKE_GH_IPA_NAME)) { 'ClassUp-ios-unsigned.ipa' } else { $env:FAKE_GH_IPA_NAME }
    $ipaPath = Join-Path $directory $ipaName
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [System.IO.Compression.ZipFile]::Open($ipaPath, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        $entries = @('Payload/App.app/Info.plist', 'Payload/App.app/App')
        if ($env:FAKE_GH_OMIT_WIDGET -ne '1') {
            $entries += 'Payload/App.app/PlugIns/ClassUpWidget.appex/Info.plist'
        }
        foreach ($entryName in $entries) {
            $entry = $archive.CreateEntry($entryName)
            $stream = $entry.Open()
            try {
                $bytes = [System.Text.Encoding]::UTF8.GetBytes('fake test artifact')
                $stream.Write($bytes, 0, $bytes.Length)
            } finally {
                $stream.Dispose()
            }
        }
    } finally {
        $archive.Dispose()
    }
    Write-Output ("fake gh: extracted artifact '{0}' to {1}" -f $artifactName, $directory)
    exit 0
}

[Console]::Error.WriteLine('fake gh: unexpected invocation: ' + $joined)
exit 2
