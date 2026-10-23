#Requires -Version 7.0
<# Explicitly authorised R2 drill: new fixture-only repository, no production DB/schedule/prune. #>
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$ResticExecutable,
    [string]$R2Vault = (Join-Path $HOME '.agroai-secrets\r2-backup'),
    [string]$ResticPasswordVault = (Join-Path $HOME '.agroai-secrets\restic-backup'),
    [string]$RunParent = (Join-Path $env:LOCALAPPDATA 'Temp\opencode'),
    [string]$PythonExecutable = (Join-Path $PSScriptRoot '..\..\server\site_simulator\.venv\Scripts\python.exe')
)

. (Join-Path $PSScriptRoot 'Save-R2Credentials.ps1')
$ErrorActionPreference = 'Stop'
$s3Secure = $passwordSecure = $s3Plain = $passwordPlain = $inputJson = $process = $null
$runId = [guid]::NewGuid().ToString('N')
$runRoot = $null
$stage = 'local_checks'
try {
    [void](Get-R2LocalSid)
    $parent = Assert-R2LocalPath $RunParent
    Assert-R2Condition ([System.IO.Directory]::Exists($parent)) 'restic_run_parent_required'
    $exe = Assert-R2LocalPath $ResticExecutable
    Assert-R2Condition ([System.IO.File]::Exists($exe) -and
        (Get-FileHash -LiteralPath $exe -Algorithm SHA256).Hash.ToLowerInvariant() -eq
        'b0dd1fd21eea5d8fe1325f55f7118213c21f36de8a261e04c0624a5ab9fd7830') 'restic_unverified_binary'
    $python = (Get-Command $PythonExecutable -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    $r2 = Assert-R2LocalPath $R2Vault
    $passwordRoot = Assert-R2LocalPath $ResticPasswordVault
    foreach ($path in @($r2, $passwordRoot)) { Assert-R2PrivateAcl $path }
    $s3File = Join-Path $r2 's3-credentials.dpapi'
    $passwordFile = Join-Path $passwordRoot 'password.dpapi'
    foreach ($path in @($s3File, $passwordFile)) {
        Assert-R2PrivateAcl $path
        Assert-R2Condition ((Get-Item -LiteralPath $path).Length -le 65536) 'restic_invalid_vault_file'
    }
    $stage = 'private_drill_root'
    $newRoot = New-R2PrivateStage $parent
    $runRoot = Join-Path $parent "restic-fixture-$runId"
    try { [System.IO.Directory]::Move($newRoot, $runRoot) }
    finally {
        if ([System.IO.Directory]::Exists($newRoot)) { [System.IO.Directory]::Delete($newRoot, $false) }
    }
    Assert-R2PrivateAcl $runRoot
    $stage = 'dpapi_decrypt'
    $s3Secure = ConvertTo-SecureString ([System.IO.File]::ReadAllText($s3File))
    $passwordSecure = ConvertTo-SecureString ([System.IO.File]::ReadAllText($passwordFile))
    $s3Plain = ConvertFrom-R2Input $s3Secure
    $passwordPlain = ConvertFrom-R2Input $passwordSecure
    $inputJson = @{ s3 = ($s3Plain | ConvertFrom-Json); password = $passwordPlain } | ConvertTo-Json -Depth 5 -Compress
    $s3Plain = $passwordPlain = $null
    $info = [System.Diagnostics.ProcessStartInfo]::new()
    $info.FileName = $python
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    foreach ($value in @((Join-Path $PSScriptRoot 'restic_fixture_drill.py'), '--run-root', $runRoot, '--restic', $exe)) {
        $info.ArgumentList.Add($value)
    }
    $stage = 'private_subprocess'
    $process = [System.Diagnostics.Process]::new()
    $process.StartInfo = $info
    [void]$process.Start()
    $stdout = $process.StandardOutput.ReadToEndAsync()
    $stderr = $process.StandardError.ReadToEndAsync()
    $process.StandardInput.Write($inputJson)
    $process.StandardInput.Close()
    $inputJson = $null
    if (-not $process.WaitForExit(1800000)) {
        $process.Kill($true)
        $process.WaitForExit()
        throw [System.InvalidOperationException]::new('restic_drill_timeout_remote_state_unconfirmed')
    }
    $stage = 'report_parse'
    $report = $stdout.GetAwaiter().GetResult() | ConvertFrom-Json
    Assert-R2Condition ($report.ok -is [bool]) 'restic_invalid_drill_report'
    $safe = [ordered]@{ ok = $report.ok; source = 'fixture'; backend = 'r2'; bucket = 'agroai-backups';
        repository_prefix = "fixture-restic-drill/$runId"; local_artifacts = $runRoot }
    foreach ($name in @('repository_retained', 'schedule_or_retention_enabled', 'production_data_used',
        'downloaded_bundle_identical', 'restored_values_times_history_events_ledger', 'original_access_revoked',
        'sequence_replay_rejected', 'push_quarantine_retained', 'encrypted_data_check', 'wrong_password_rejected', 'original_fixture_unchanged')) {
        $property = $report.PSObject.Properties[$name]
        if ($null -ne $property -and $property.Value -is [bool]) { $safe[$name] = $property.Value }
    }
    foreach ($name in @('acquisition_frames', 'restored_cursor', 'history_rows')) {
        $property = $report.PSObject.Properties[$name]
        if ($null -ne $property -and $property.Value -is [long] -and $property.Value -ge 0 -and $property.Value -le 10000) {
            $safe[$name] = $property.Value
        }
    }
    foreach ($name in @('error', 'stage', 'snapshot_id', 'restic_version')) {
        $property = $report.PSObject.Properties[$name]
        if ($null -ne $property -and $property.Value -is [string] -and $property.Value -cmatch '^[a-z0-9_.-]{1,100}$') {
            $safe[$name] = $property.Value
        }
    }
    $safe | ConvertTo-Json -Compress
    if ($process.ExitCode -ne 0 -or -not $safe.ok) { exit 1 }
} catch {
    $code = 'restic_local_drill_failed'
    if ($_.Exception.Message -cmatch '^(r2|restic)_[a-z_]+$') { $code = $_.Exception.Message }
    [ordered]@{ ok = $false; error = $code; stage = $stage; kind = $_.Exception.GetType().Name;
        repository_prefix = "fixture-restic-drill/$runId"; local_artifacts = $runRoot } | ConvertTo-Json -Compress
    exit 1
} finally {
    $s3Plain = $passwordPlain = $inputJson = $null
    foreach ($value in @($s3Secure, $passwordSecure)) { if ($null -ne $value) { $value.Dispose() } }
    if ($null -ne $process) {
        try { if (-not $process.HasExited) { $process.Kill($true); $process.WaitForExit() } } catch { }
        $process.Dispose()
    }
}
