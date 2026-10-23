#Requires -Version 7.0
<# Local hidden input only. Does NOT initialise a repository or contact R2. #>
[CmdletBinding()]
param([string]$PasswordVault = (Join-Path $HOME '.agroai-secrets\restic-backup'))

. (Join-Path $PSScriptRoot 'Save-R2Credentials.ps1')

function Save-ResticPasswordSet {
    param(
        [string]$Path,
        [System.Security.SecureString]$Password,
        [System.Security.SecureString]$Repeat,
        [bool]$RecoveryCopyConfirmed = $false
    )
    [void](Get-R2LocalSid)
    $full = Assert-R2LocalPath $Path
    $parent = [System.IO.Path]::GetDirectoryName($full)
    Assert-R2Condition ([System.IO.Directory]::Exists($parent)) 'restic_parent_required'
    Assert-R2Condition (-not (Test-Path -LiteralPath $full)) 'restic_destination_exists'
    Assert-R2Condition $RecoveryCopyConfirmed 'restic_recovery_copy_required'
    $plain = $again = $stage = $null
    $firstBytes = $secondBytes = $null
    try {
        $plain = ConvertFrom-R2Input $Password
        $again = ConvertFrom-R2Input $Repeat
        # Preserve the exact password, including symbols/spaces: never Trim or normalise it.
        Assert-R2Condition ($plain.Length -ge 32 -and $plain.Length -le 1024 -and
            $plain -notmatch '[\x00-\x1f\x7f]') 'restic_password_length_or_control_character'
        $encoding = [System.Text.UTF8Encoding]::new($false, $true)
        $firstBytes = $encoding.GetBytes($plain)
        $secondBytes = $encoding.GetBytes($again)
        Assert-R2Condition ($firstBytes.Length -eq $secondBytes.Length) 'restic_password_mismatch'
        $difference = 0
        for ($index = 0; $index -lt $firstBytes.Length; $index++) {
            $difference = $difference -bor ($firstBytes[$index] -bxor $secondBytes[$index])
        }
        Assert-R2Condition ($difference -eq 0) 'restic_password_mismatch'
        $stage = New-R2PrivateStage $parent
        Write-R2PrivateText (Join-Path $stage 'password.dpapi') (Protect-R2Text $plain)
        Write-R2PrivateText (Join-Path $stage 'README.txt') @'
Restic password: Windows DPAPI CurrentUser + user-only ACL. No plaintext password file.
Keep an independent recovery copy (e.g. paper). This vault alone is NOT recovery.
These files require this Windows user/profile; they cannot be copied directly to Pi.
No repository, R2 upload, backup schedule, or password rotation has been performed.
Saving a different password later would NOT change the password of any existing repository.
Do not upload this vault to Git, chat, OneDrive, or the backup repository itself.
'@
        Assert-R2PrivateAcl $stage
        foreach ($name in @('password.dpapi', 'README.txt')) {
            Assert-R2PrivateAcl (Join-Path $stage $name)
        }
        [System.IO.Directory]::Move($stage, $full)
        $stage = $null
        return $full
    } finally {
        $plain = $again = $null
        foreach ($bytes in @($firstBytes, $secondBytes)) {
            if ($null -ne $bytes) { [Array]::Clear($bytes, 0, $bytes.Length) }
        }
        if ($null -ne $stage -and [System.IO.Directory]::Exists($stage)) {
            foreach ($name in @('password.dpapi', 'README.txt')) {
                $file = Join-Path $stage $name
                if ([System.IO.File]::Exists($file)) { [System.IO.File]::Delete($file) }
            }
            [System.IO.Directory]::Delete($stage, $false)
        }
    }
}

function Invoke-ResticPasswordPrompt {
    param([string]$Path)
    [void](Get-R2LocalSid)
    $full = Assert-R2LocalPath $Path
    Assert-R2Condition (-not (Test-Path -LiteralPath $full)) 'restic_destination_exists'
    Assert-R2Condition ([System.IO.Directory]::Exists([System.IO.Path]::GetDirectoryName($full))) 'restic_parent_required'
    Write-Host 'LOCAL PASSWORD SAVE ONLY. No cloud or repository changes.'
    Write-Host 'First keep an independent recovery copy, e.g. on paper in a safe place.'
    Write-Host 'The next question expects only the word SAVED, NOT your password.'
    $confirmation = Read-Host 'Recovery copy outside this Windows profile/Pi? Type SAVED to confirm'
    Assert-R2Condition ($confirmation -ceq 'SAVED') 'restic_recovery_copy_required'
    $first = $second = $null
    try {
        $first = Read-Host 'New restic password (hidden)' -AsSecureString
        $second = Read-Host 'Repeat restic password (hidden)' -AsSecureString
        $saved = Save-ResticPasswordSet -Path $full -Password $first -Repeat $second -RecoveryCopyConfirmed $true
        Write-Host 'SAVED: restic password encrypted with Windows DPAPI; user-only ACLs verified.'
        Write-Host "Vault: $saved"
        Write-Host 'Keep the independent recovery copy. No restic repository or upload has been created.'
    } finally {
        foreach ($value in @($first, $second)) {
            if ($null -ne $value) { $value.Dispose() }
        }
    }
}

if ($MyInvocation.InvocationName -ne '.') {
    $ErrorActionPreference = 'Stop'
    try { Invoke-ResticPasswordPrompt -Path $PasswordVault }
    catch {
        $code = 'restic_password_save_failed'
        if ($_.Exception.Message -cmatch '^(r2|restic)_[a-z_]+$') { $code = $_.Exception.Message }
        [Console]::Error.WriteLine("NOT SAVED OR INCOMPLETE: $code. Do not paste your password into chat.")
        exit 1
    }
}
