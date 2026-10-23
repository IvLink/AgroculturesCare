#Requires -Version 7.0
<# Synthetic passwords ONLY. Does not read the user's password or contact R2. #>
[CmdletBinding()]
param([Parameter(Mandatory)][string]$ScratchParent)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Save-ResticPassword.ps1')
$tests = 0

function Assert-Test {
    param([bool]$Value, [string]$Code)
    if (-not $Value) { throw "TEST_FAILED: $Code" }
}

function Save-TestPassword {
    param([string]$Path, [string]$First = ('a' * 32), [string]$Second = ('a' * 32), [bool]$Recovery = $true)
    $one = ConvertTo-SecureString $First -AsPlainText -Force
    $two = ConvertTo-SecureString $Second -AsPlainText -Force
    try { return Save-ResticPasswordSet -Path $Path -Password $one -Repeat $two -RecoveryCopyConfirmed $Recovery }
    finally { $one.Dispose(); $two.Dispose() }
}

function Assert-Rejected {
    param([scriptblock]$Action, [string]$Code)
    try { & $Action | Out-Null }
    catch { Assert-Test ($_.Exception.Message -eq $Code) 'wrong_error'; return }
    throw 'TEST_FAILED: unsafe_operation_accepted'
}

$parent = Assert-R2LocalPath $ScratchParent
$root = New-R2PrivateStage $parent
try {
    $target = Join-Path $root 'roundtrip'
    # A deliberately nonrandom synthetic string; it must be preserved byte-for-byte, not trimmed.
    $password = ' ' + ('x' * 30) + '$!'
    Assert-Test ((Save-TestPassword $target $password $password) -eq $target) 'saved_path'
    $secure = ConvertTo-SecureString ([System.IO.File]::ReadAllText((Join-Path $target 'password.dpapi')))
    try { Assert-Test ((ConvertFrom-R2Input $secure) -ceq $password) 'exact_roundtrip' }
    finally { $secure.Dispose() }
    Assert-R2PrivateAcl $target
    foreach ($file in Get-ChildItem -LiteralPath $target -File) {
        Assert-R2PrivateAcl $file.FullName
        Assert-Test (-not [System.IO.File]::ReadAllText($file.FullName).Contains($password)) 'plaintext_on_disk'
    }
    $tests++

    $before = (Get-FileHash -LiteralPath (Join-Path $target 'password.dpapi')).Hash
    Assert-Rejected { Save-TestPassword $target } 'restic_destination_exists'
    Assert-Test ((Get-FileHash -LiteralPath (Join-Path $target 'password.dpapi')).Hash -eq $before) 'existing_changed'
    $tests++

    foreach ($case in @(
        @{ First = ('a' * 31); Second = ('a' * 31); Error = 'restic_password_length_or_control_character' },
        @{ First = ('a' * 1025); Second = ('a' * 1025); Error = 'restic_password_length_or_control_character' },
        @{ First = ('a' * 32) + "`n"; Second = ('a' * 32) + "`n"; Error = 'restic_password_length_or_control_character' },
        @{ First = ('a' * 32) + [char]0; Second = ('a' * 32) + [char]0; Error = 'restic_password_length_or_control_character' },
        @{ First = ('a' * 32); Second = ('A' * 32); Error = 'restic_password_mismatch' }
    )) {
        $invalid = Join-Path $root ('invalid-' + $tests)
        Assert-Rejected { Save-TestPassword $invalid $case.First $case.Second } $case.Error
        Assert-Test (-not (Test-Path -LiteralPath $invalid)) 'invalid_password_written'
        $tests++
    }
    Assert-Rejected { Save-TestPassword (Join-Path $root 'no-recovery') -Recovery $false } 'restic_recovery_copy_required'
    $tests++

    $original = ${function:Write-R2PrivateText}
    try {
        function Write-R2PrivateText {
            param([string]$Path, [string]$Text)
            if ($Path.EndsWith('README.txt')) { throw 'restic_synthetic_failure' }
            & $original -Path $Path -Text $Text
        }
        Assert-Rejected { Save-TestPassword (Join-Path $root 'partial') } 'restic_synthetic_failure'
        Assert-Test (@(Get-ChildItem -LiteralPath $root -Directory -Filter '.r2-vault-*').Count -eq 0) 'stage_not_cleaned'
        Assert-Test (-not (Test-Path -LiteralPath (Join-Path $root 'partial'))) 'partial_published'
    } finally { ${function:Write-R2PrivateText} = $original }
    $tests++

    $script:hiddenCalls = 0
    try {
        function Read-Host {
            param([string]$Prompt, [switch]$AsSecureString)
            if ($AsSecureString) {
                $script:hiddenCalls++
                return ConvertTo-SecureString ('z' * 32) -AsPlainText -Force
            }
            return 'SAVED'
        }
        $promptPath = Join-Path $root 'prompt'
        $output = @(Invoke-ResticPasswordPrompt $promptPath *>&1) -join "`n"
        Assert-Test ($script:hiddenCalls -eq 2 -and $output.Contains('SAVED:')) 'prompt_flow'
        Assert-Test (-not $output.Contains(('z' * 32))) 'password_in_output'
        Assert-Test ($promptPath -ne (Join-Path $HOME '.agroai-secrets\r2-backup')) 'wrong_vault_default'
    } finally { Remove-Item Function:\Read-Host }
    $tests++

    $output = @(& (Join-Path $PSHOME 'pwsh.exe') -NoProfile -File (Join-Path $PSScriptRoot 'Save-ResticPassword.ps1') `
        -PasswordVault $target 2>&1) -join "`n"
    Assert-Test ($LASTEXITCODE -eq 1 -and $output.Contains('restic_destination_exists')) 'entrypoint_existing'
    Assert-Test ((Get-FileHash -LiteralPath (Join-Path $target 'password.dpapi')).Hash -eq $before) 'entrypoint_changed_vault'
    $tests++

    Write-Host "PASS: $tests synthetic restic-password tests. No real password, cloud or repository used."
} finally { Write-Host "Synthetic artifacts: $root" }
