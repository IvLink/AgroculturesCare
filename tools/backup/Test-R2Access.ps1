#Requires -Version 7.0
<# Authorised one-object remote probe. Never displays/exports credentials or operator API Token. #>
[CmdletBinding()]
param(
    [string]$Vault = (Join-Path $HOME '.agroai-secrets\r2-backup'),
    [string]$ExpectedBucket = 'agroai-backups',
    [string]$PythonExecutable = 'python'
)

. (Join-Path $PSScriptRoot 'Save-R2Credentials.ps1')
$ErrorActionPreference = 'Stop'
$secure = $plain = $process = $null
$probeId = [guid]::NewGuid().ToString('N')
$stage = 'vault_checks'
try {
    [void](Get-R2LocalSid)
    $root = Assert-R2LocalPath $Vault
    Assert-R2PrivateAcl $root
    $file = Join-Path $root 's3-credentials.dpapi'
    Assert-R2PrivateAcl $file
    Assert-R2Condition ((Get-Item -LiteralPath $file).Length -le 65536) 'r2_invalid_vault_file'
    $stage = 'dpapi_decrypt'
    $secure = ConvertTo-SecureString -String ([System.IO.File]::ReadAllText($file)) -ErrorAction Stop
    $plain = ConvertFrom-R2Input $secure
    $stage = 'python_start'
    $info = [System.Diagnostics.ProcessStartInfo]::new()
    $info.FileName = (Get-Command $PythonExecutable -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.ArgumentList.Add((Join-Path $PSScriptRoot 'r2_probe.py'))
    $info.ArgumentList.Add('--probe-id')
    $info.ArgumentList.Add($probeId)
    $info.ArgumentList.Add('--expected-bucket')
    $info.ArgumentList.Add($ExpectedBucket)
    $process = [System.Diagnostics.Process]::new()
    $process.StartInfo = $info
    [void]$process.Start()
    $stdout = $process.StandardOutput.ReadToEndAsync()
    $stderr = $process.StandardError.ReadToEndAsync()
    # Credentials travel through an anonymous OS pipe, not argv/env/temp files/tool output.
    $stage = 'private_pipe_send'
    $process.StandardInput.Write($plain)
    $process.StandardInput.Close()
    $plain = $null
    $stage = 'probe_wait'
    if (-not $process.WaitForExit(240000)) {
        $process.Kill($true)
        $process.WaitForExit()
        throw [System.InvalidOperationException]::new('r2_probe_timeout_cleanup_unconfirmed')
    }
    # Only the allowlisted JSON report from our child is printed; stderr is NEVER echoed.
    $stage = 'report_parse'
    $report = $stdout.GetAwaiter().GetResult() | ConvertFrom-Json -ErrorAction Stop
    Assert-R2Condition ($report.ok -is [bool]) 'r2_invalid_probe_report'
    $safe = [ordered]@{ ok = $report.ok; bucket = $ExpectedBucket; object_key = "agroai-access-check/$probeId.json" }
    foreach ($name in @('written', 'read_verified', 'deleted', 'absence_verified')) {
        $property = $report.PSObject.Properties[$name]
        $safe[$name] = $null -ne $property -and $property.Value -is [bool] -and $property.Value
    }
    foreach ($name in @('error', 'cleanup_error')) {
        $property = $report.PSObject.Properties[$name]
        $value = if ($null -ne $property) { $property.Value } else { $null }
        $safe[$name] = if ($null -eq $value) { $null } elseif ($value -is [string] -and $value -cmatch '^[a-z_0-9]{1,80}$') { $value } else { 'r2_probe_failure' }
    }
    $safe | ConvertTo-Json -Compress
    if ($process.ExitCode -ne 0 -or -not $safe.ok) { exit 1 }
} catch {
    $code = 'r2_local_probe_failed'
    if ($_.Exception.Message -cmatch '^r2_[a-z_]+$') { $code = $_.Exception.Message }
    [ordered]@{ ok = $false; error = $code; stage = $stage; kind = $_.Exception.GetType().Name;
        object_key = "agroai-access-check/$probeId.json" } | ConvertTo-Json -Compress
    exit 1
} finally {
    $plain = $null
    if ($null -ne $secure) { $secure.Dispose() }
    if ($null -ne $process) {
        try {
            if (-not $process.HasExited) { $process.Kill($true); $process.WaitForExit() }
        } catch { }  # Cleanup must not leak process/provider details to the terminal.
        $process.Dispose()
    }
}
