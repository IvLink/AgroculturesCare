#Requires -Version 7.0
<# Synthetic credentials ONLY. No user secret paths, clipboard, UI, cloud or network. #>
[CmdletBinding()]
param([Parameter(Mandatory)][string]$ScratchParent)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Save-R2Credentials.ps1')

$tests = 0
$root = $null

function Test-Assert {
    param([bool]$Condition, [string]$Code)
    if (-not $Condition) { throw "TEST_FAILED: $Code" }
}

function Test-Rejected {
    param([scriptblock]$Action, [string]$Code)
    try { & $Action | Out-Null }
    catch {
        Test-Assert ($_.Exception.Message -eq $Code) 'wrong_rejection_code'
        return
    }
    throw 'TEST_FAILED: invalid_operation_was_accepted'
}

function Test-Decrypt {
    param([string]$Path)
    $secure = ConvertTo-SecureString -String ([System.IO.File]::ReadAllText($Path)) -ErrorAction Stop
    try { return (ConvertFrom-R2Input $secure) | ConvertFrom-Json }
    finally { $secure.Dispose() }
}

function Test-Save {
    param([string]$Target, [hashtable]$Override = @{}, [switch]$WithoutToken)
    $data = @{
        AccountId = ('1' * 32); AccessKeyId = ('2' * 32); SecretAccessKey = ('3' * 64)
        Endpoint = ('https://' + ('1' * 32) + '.r2.cloudflarestorage.com')
        ApiToken = ('cfat_' + ('x' * 40))
    }
    foreach ($key in $Override.Keys) {
        if ($key -ne 'Bucket') { $data[$key] = $Override[$key] }
    }
    $secure = @{}
    try {
        foreach ($key in $data.Keys) {
            $secure[$key] = ConvertTo-SecureString -String $data[$key] -AsPlainText -Force
        }
        if ($WithoutToken) {
            $secure.ApiToken.Dispose()
            $secure.ApiToken = $null
        }
        $bucket = if ($Override.ContainsKey('Bucket')) { $Override.Bucket } else { 'fixture-backups' }
        return Save-R2CredentialSet -Path $Target -Bucket $bucket @secure
    } finally {
        foreach ($value in $secure.Values) {
            if ($null -ne $value) { $value.Dispose() }
        }
    }
}

try {
    [void](Get-R2LocalSid)
    $parent = Assert-R2LocalPath $ScratchParent
    Test-Assert ([System.IO.Directory]::Exists($parent)) 'scratch_parent_missing'
    $root = New-R2PrivateStage $parent

    $vault = Join-Path $root 'roundtrip'
    $saved = Test-Save $vault
    Test-Assert ($saved -eq $vault) 'saved_path'
    $s3 = Test-Decrypt (Join-Path $vault 's3-credentials.dpapi')
    $token = Test-Decrypt (Join-Path $vault 'cloudflare-token.dpapi')
    Test-Assert ($s3.format -eq 'agroai-r2-s3-credentials' -and $s3.version -eq 1 -and
        $s3.account_id -eq ('1' * 32) -and $s3.bucket -eq 'fixture-backups' -and
        $s3.access_key_id -eq ('2' * 32) -and $s3.secret_access_key -eq ('3' * 64) -and
        $s3.endpoint -eq ('https://' + ('1' * 32) + '.r2.cloudflarestorage.com')) 's3_roundtrip'
    Test-Assert ($token.format -eq 'agroai-cloudflare-api-token' -and $token.api_token -eq ('cfat_' + ('x' * 40))) 'token_roundtrip'
    $tests++

    Assert-R2PrivateAcl $vault
    foreach ($file in Get-ChildItem -LiteralPath $vault -File) {
        Assert-R2PrivateAcl $file.FullName
        $content = [System.IO.File]::ReadAllText($file.FullName)
        foreach ($secret in @(('1' * 32), ('2' * 32), ('3' * 64), ('cfat_' + ('x' * 40)))) {
            Test-Assert (-not $content.Contains($secret)) 'plaintext_on_disk'
        }
    }
    $tests++

    $before = (Get-FileHash -LiteralPath (Join-Path $vault 's3-credentials.dpapi')).Hash
    Test-Rejected { Test-Save $vault } 'r2_destination_exists'
    Test-Assert ((Get-FileHash -LiteralPath (Join-Path $vault 's3-credentials.dpapi')).Hash -eq $before) 'existing_vault_changed'
    $tests++

    $noToken = Join-Path $root 'optional-token'
    [void](Test-Save $noToken -WithoutToken)
    Test-Assert (-not (Test-Path -LiteralPath (Join-Path $noToken 'cloudflare-token.dpapi'))) 'optional_token_written'
    Test-Assert ((Test-Decrypt (Join-Path $noToken 's3-credentials.dpapi')).access_key_id -eq ('2' * 32)) 'optional_token_s3_missing'
    $tests++

    $cases = @(
        @{ Field = 'AccountId'; Value = 'bad'; Code = 'r2_invalid_account_id' },
        @{ Field = 'AccessKeyId'; Value = 'bad'; Code = 'r2_invalid_access_key_id' },
        @{ Field = 'SecretAccessKey'; Value = 'bad'; Code = 'r2_invalid_secret_access_key' },
        @{ Field = 'Bucket'; Value = 'not/a/bucket'; Code = 'r2_invalid_bucket_name' },
        @{ Field = 'ApiToken'; Value = "cfat_abc`nxyz01234567890123456789"; Code = 'r2_invalid_api_token' },
        @{ Field = 'Endpoint'; Value = ('http://' + ('1' * 32) + '.r2.cloudflarestorage.com'); Code = 'r2_invalid_or_foreign_endpoint' },
        @{ Field = 'Endpoint'; Value = ('https://' + ('4' * 32) + '.r2.cloudflarestorage.com'); Code = 'r2_invalid_or_foreign_endpoint' },
        @{ Field = 'Endpoint'; Value = ('https://' + ('1' * 32) + '.r2.cloudflarestorage.com/bucket'); Code = 'r2_invalid_or_foreign_endpoint' },
        @{ Field = 'Endpoint'; Value = 'https://example.com'; Code = 'r2_invalid_or_foreign_endpoint' },
        @{ Field = 'Endpoint'; Value = ('https://user@' + ('1' * 32) + '.r2.cloudflarestorage.com'); Code = 'r2_invalid_or_foreign_endpoint' },
        @{ Field = 'Endpoint'; Value = ('https://' + ('1' * 32) + '.r2.cloudflarestorage.com/?token=no'); Code = 'r2_invalid_or_foreign_endpoint' }
    )
    foreach ($case in $cases) {
        $target = Join-Path $root ('invalid-' + $tests)
        $override = @{ $case.Field = $case.Value }
        Test-Rejected { Test-Save $target $override } $case.Code
        Test-Assert (-not (Test-Path -LiteralPath $target)) 'invalid_input_wrote_vault'
        $tests++
    }

    foreach ($jurisdiction in @('eu', 'us', 'fedramp')) {
        $target = Join-Path $root ('jurisdiction-' + $jurisdiction)
        $endpointValue = 'https://' + ('1' * 32) + ".$jurisdiction.r2.cloudflarestorage.com/"
        [void](Test-Save $target @{ Endpoint = $endpointValue })
        Test-Assert ((Test-Decrypt (Join-Path $target 's3-credentials.dpapi')).endpoint -eq $endpointValue.TrimEnd('/')) 'jurisdiction_endpoint'
        $tests++
    }

    $checkout = Join-Path $root 'checkout'
    [void][System.IO.Directory]::CreateDirectory($checkout)
    [System.IO.File]::WriteAllText((Join-Path $checkout '.git'), 'gitdir: synthetic')
    Test-Rejected { Test-Save (Join-Path $checkout 'output') } 'r2_git_checkout_refused'
    $tests++

    $cloud = Join-Path $root 'OneDrive'
    [void][System.IO.Directory]::CreateDirectory($cloud)
    Test-Rejected { Test-Save (Join-Path $cloud 'output') } 'r2_onedrive_refused'
    $tests++

    $junction = Join-Path $root 'junction'
    [void](New-Item -ItemType Junction -Path $junction -Target $vault)
    Test-Rejected { Test-Save (Join-Path $junction 'output') } 'r2_reparse_point_refused'
    [System.IO.Directory]::Delete($junction, $false)
    $tests++

    Test-Rejected { Test-Save (Join-Path $root 'missing-parent\output') } 'r2_parent_required'
    Test-Rejected { Test-Save 'relative\output' } 'r2_local_absolute_path_required'
    Test-Rejected { Test-Save '\\server\share\output' } 'r2_local_absolute_path_required'
    $tests++

    # Inject failure after the first encrypted file: only this invocation's stage is removed.
    $originalWrite = ${function:Write-R2PrivateText}
    try {
        function Write-R2PrivateText {
            param([string]$Path, [string]$Text)
            if ($Path.EndsWith('cloudflare-token.dpapi')) { throw 'r2_synthetic_write_failure' }
            & $originalWrite -Path $Path -Text $Text
        }
        $target = Join-Path $root 'interrupted'
        Test-Rejected { Test-Save $target } 'r2_synthetic_write_failure'
        Test-Assert (-not (Test-Path -LiteralPath $target)) 'partial_vault_published'
        Test-Assert (@(Get-ChildItem -LiteralPath $root -Directory -Filter '.r2-vault-*').Count -eq 0) 'staging_not_cleaned'
        Test-Assert ((Get-FileHash -LiteralPath (Join-Path $vault 's3-credentials.dpapi')).Hash -eq $before) 'other_vault_changed'
    } finally { ${function:Write-R2PrivateText} = $originalWrite }
    $tests++

    # Exercise the interactive workflow with a synthetic hidden-input provider, not real Read-Host.
    $script:promptIndex = 0
    $script:promptValues = @(('1' * 32), ('2' * 32), ('3' * 64),
        ('https://' + ('1' * 32) + '.r2.cloudflarestorage.com'), ('cfat_' + ('x' * 40)))
    try {
        function Read-Host {
            param([string]$Prompt, [switch]$AsSecureString)
            Test-Assert $AsSecureString.IsPresent 'input_was_not_hidden'
            $value = $script:promptValues[$script:promptIndex]
            $script:promptIndex++
            return ConvertTo-SecureString -String $value -AsPlainText -Force
        }
        $target = Join-Path $root 'prompt-workflow'
        $output = @(Invoke-R2CredentialPrompt -Path $target -Bucket 'fixture-backups' *>&1) -join "`n"
        Test-Assert ($script:promptIndex -eq 5 -and $output.Contains('SAVED:')) 'prompt_workflow_failed'
        foreach ($value in $script:promptValues) {
            Test-Assert (-not $output.Contains($value)) 'secret_in_prompt_output'
        }
        Test-Assert ((Test-Decrypt (Join-Path $target 's3-credentials.dpapi')).secret_access_key -eq ('3' * 64)) 'prompt_saved_wrong_values'
    } finally { Remove-Item Function:\Read-Host }
    $tests++

    # Executable entrypoint must fail safely before prompting when the destination already exists.
    $processOutput = @(& (Join-Path $PSHOME 'pwsh.exe') -NoProfile -File (Join-Path $PSScriptRoot 'Save-R2Credentials.ps1') `
        -Destination $vault 2>&1) -join "`n"
    Test-Assert ($LASTEXITCODE -eq 1 -and $processOutput.Contains('r2_destination_exists')) 'entrypoint_did_not_fail_closed'
    Test-Assert ((Get-FileHash -LiteralPath (Join-Path $vault 's3-credentials.dpapi')).Hash -eq $before) 'entrypoint_changed_existing_vault'
    $tests++

    # Real PS -> private stdin -> Python handoff, but mismatched bucket MUST stop before any network.
    $probeOutput = @(& (Join-Path $PSHOME 'pwsh.exe') -NoProfile -File (Join-Path $PSScriptRoot 'Test-R2Access.ps1') `
        -Vault $vault -ExpectedBucket 'different-backup-bucket' 2>&1) -join "`n"
    Test-Assert ($LASTEXITCODE -eq 1) 'probe_wrong_bucket_exit'
    $probeReport = $probeOutput | ConvertFrom-Json
    Test-Assert (-not $probeReport.ok -and -not $probeReport.written -and
        $probeReport.error -eq 'invalid_configuration_or_local_failure') 'probe_wrong_bucket_not_rejected'
    foreach ($value in @(('1' * 32), ('2' * 32), ('3' * 64), ('cfat_' + ('x' * 40)))) {
        Test-Assert (-not $probeOutput.Contains($value)) 'probe_printed_secret'
    }
    Test-Assert ((Get-FileHash -LiteralPath (Join-Path $vault 's3-credentials.dpapi')).Hash -eq $before) 'probe_changed_vault'
    $tests++

    Write-Host "PASS: $tests synthetic Windows tests; DPAPI roundtrip, user-only ACLs, rejection and cleanup. No real keys/network used."
} finally {
    if ($null -ne $root -and [System.IO.Directory]::Exists($root)) {
        # This is a newly generated synthetic test tree, not the user's vault.
        # Keep it for inspection rather than recursively deleting any paths.
        Write-Host "Synthetic test artifacts: $root"
    }
}
