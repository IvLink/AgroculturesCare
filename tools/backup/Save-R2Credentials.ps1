#Requires -Version 7.0
<#
.SYNOPSIS
Save R2 credentials in a new local Windows DPAPI vault. No network requests.
.DESCRIPTION
Run interactively without secret arguments. The default vault is outside Git/OneDrive.
DPAPI binds these files to this Windows user/profile; they are NOT Pi config files.
#>
[CmdletBinding()]
param(
    [string]$Destination = (Join-Path $HOME '.agroai-secrets\r2-backup'),
    [string]$BucketName = 'agroai-backups'
)

Set-StrictMode -Version Latest

function Assert-R2Condition {
    param([bool]$Condition, [string]$Code)
    if (-not $Condition) { throw [System.InvalidOperationException]::new($Code) }
}

function Get-R2LocalSid {
    Assert-R2Condition $IsWindows 'r2_windows_required'
    return [System.Security.Principal.WindowsIdentity]::GetCurrent().User
}

function Assert-R2LocalPath {
    param([string]$Path)
    Assert-R2Condition ([System.IO.Path]::IsPathFullyQualified($Path) -and $Path -match '^[A-Za-z]:[\\/]') 'r2_local_absolute_path_required'
    $full = [System.IO.Path]::GetFullPath($Path)
    Assert-R2Condition ($full.Substring(3) -notmatch '[<>:"|?*\x00-\x1f]') 'r2_invalid_path'
    # Check every existing ancestor; never follow junctions/symlinks into another location.
    $current = [System.IO.DirectoryInfo]::new($full)
    while ($null -ne $current) {
        Assert-R2Condition ($current.Name -notmatch '^OneDrive($| - )') 'r2_onedrive_refused'
        Assert-R2Condition (-not [System.IO.Directory]::Exists((Join-Path $current.FullName '.git')) -and
            -not [System.IO.File]::Exists((Join-Path $current.FullName '.git'))) 'r2_git_checkout_refused'
        if ($current.Exists) {
            Assert-R2Condition (($current.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -eq 0) 'r2_reparse_point_refused'
        }
        $current = $current.Parent
    }
    foreach ($name in @('OneDrive', 'OneDriveConsumer', 'OneDriveCommercial')) {
        $cloud = [Environment]::GetEnvironmentVariable($name)
        if (-not [string]::IsNullOrWhiteSpace($cloud)) {
            $cloud = [System.IO.Path]::GetFullPath($cloud).TrimEnd('\', '/')
            Assert-R2Condition (-not $full.Equals($cloud, [StringComparison]::OrdinalIgnoreCase) -and
                -not $full.StartsWith($cloud + '\', [StringComparison]::OrdinalIgnoreCase)) 'r2_onedrive_refused'
        }
    }
    return $full
}

function New-R2PrivateAcl {
    param([switch]$Directory)
    $sid = Get-R2LocalSid
    if ($Directory) {
        $acl = [System.Security.AccessControl.DirectorySecurity]::new()
        $rule = [System.Security.AccessControl.FileSystemAccessRule]::new($sid, 'FullControl',
            'ContainerInherit, ObjectInherit', 'None', 'Allow')
    } else {
        $acl = [System.Security.AccessControl.FileSecurity]::new()
        $rule = [System.Security.AccessControl.FileSystemAccessRule]::new($sid, 'FullControl', 'Allow')
    }
    $acl.SetOwner($sid)
    $acl.SetAccessRuleProtection($true, $false)
    $acl.AddAccessRule($rule)
    return $acl
}

function Assert-R2PrivateAcl {
    param([string]$Path)
    $sid = (Get-R2LocalSid).Value
    $item = Get-Item -LiteralPath $Path -Force -ErrorAction Stop
    $acl = Get-Acl -LiteralPath $Path -ErrorAction Stop
    $rules = @($acl.GetAccessRules($true, $true, [System.Security.Principal.SecurityIdentifier]))
    Assert-R2Condition (($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -eq 0 -and
        $acl.AreAccessRulesProtected -and $acl.GetOwner([System.Security.Principal.SecurityIdentifier]).Value -eq $sid -and
        $rules.Count -eq 1 -and $rules[0].IdentityReference.Value -eq $sid -and
        $rules[0].AccessControlType -eq 'Allow' -and $rules[0].FileSystemRights -eq 'FullControl') 'r2_private_acl_required'
}

function New-R2PrivateStage {
    param([string]$Parent)
    $stage = Join-Path $Parent ('.r2-vault-' + [guid]::NewGuid().ToString('N'))
    Assert-R2Condition (-not (Test-Path -LiteralPath $stage)) 'r2_stage_exists'
    [void][System.IO.FileSystemAclExtensions]::CreateDirectory((New-R2PrivateAcl -Directory), $stage)
    Assert-R2PrivateAcl $stage
    return $stage
}

function Write-R2PrivateText {
    param([string]$Path, [string]$Text)
    $stream = [System.IO.FileSystemAclExtensions]::Create([System.IO.FileInfo]::new($Path),
        [System.IO.FileMode]::CreateNew, [System.Security.AccessControl.FileSystemRights]::Write,
        [System.IO.FileShare]::None, 4096, [System.IO.FileOptions]::WriteThrough, (New-R2PrivateAcl))
    $bytes = $null
    try {
        Assert-R2PrivateAcl $Path
        $bytes = [System.Text.UTF8Encoding]::new($false).GetBytes($Text)
        $stream.Write($bytes, 0, $bytes.Length)
        $stream.Flush($true)
    } finally {
        if ($null -ne $bytes) { [Array]::Clear($bytes, 0, $bytes.Length) }
        $stream.Dispose()
    }
}

function Protect-R2Text {
    param([string]$Text)
    $secure = ConvertTo-SecureString -String $Text -AsPlainText -Force
    try { return ConvertFrom-SecureString -SecureString $secure -ErrorAction Stop }
    finally { $secure.Dispose() }
}

function ConvertFrom-R2Input {
    param([System.Security.SecureString]$Value)
    $pointer = [IntPtr]::Zero
    try {
        $pointer = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
        return [System.Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    } finally {
        if ($pointer -ne [IntPtr]::Zero) { [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
    }
}

function Save-R2CredentialSet {
    param(
        [string]$Path, [string]$Bucket,
        [System.Security.SecureString]$AccountId,
        [System.Security.SecureString]$AccessKeyId,
        [System.Security.SecureString]$SecretAccessKey,
        [System.Security.SecureString]$Endpoint,
        [System.Security.SecureString]$ApiToken
    )
    $full = Assert-R2LocalPath $Path
    $parent = [System.IO.Path]::GetDirectoryName($full)
    Assert-R2Condition ([System.IO.Directory]::Exists($parent)) 'r2_parent_required'
    Assert-R2Condition (-not (Test-Path -LiteralPath $full)) 'r2_destination_exists'
    $account = $access = $secret = $url = $token = $s3Json = $tokenJson = $null
    $stage = $null
    try {
        $account = (ConvertFrom-R2Input $AccountId).Trim()
        $access = (ConvertFrom-R2Input $AccessKeyId).Trim()
        $secret = (ConvertFrom-R2Input $SecretAccessKey).Trim()
        $url = (ConvertFrom-R2Input $Endpoint).Trim()
        $token = if ($null -ne $ApiToken) { (ConvertFrom-R2Input $ApiToken).Trim() } else { '' }
        Assert-R2Condition ($account -cmatch '^[0-9a-f]{32}$') 'r2_invalid_account_id'
        Assert-R2Condition ($access -cmatch '^[0-9a-f]{32}$') 'r2_invalid_access_key_id'
        Assert-R2Condition ($secret -cmatch '^[0-9a-f]{64}$') 'r2_invalid_secret_access_key'
        Assert-R2Condition ($Bucket -cmatch '^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$') 'r2_invalid_bucket_name'
        Assert-R2Condition ($token.Length -eq 0 -or ($token.Length -ge 20 -and $token.Length -le 8192 -and
            $token -cmatch '^[\x21-\x7e]+$')) 'r2_invalid_api_token'
        $uri = $null
        $parsed = [uri]::TryCreate($url, [UriKind]::Absolute, [ref]$uri)
        Assert-R2Condition ($parsed -and $uri.Scheme -eq 'https' -and $uri.Port -eq 443 -and
            $uri.UserInfo -eq '' -and $uri.Query -eq '' -and $uri.Fragment -eq '' -and
            $uri.AbsolutePath -eq '/' -and $uri.Host -in @(
                "$account.r2.cloudflarestorage.com", "$account.eu.r2.cloudflarestorage.com",
                "$account.us.r2.cloudflarestorage.com", "$account.fedramp.r2.cloudflarestorage.com")) 'r2_invalid_or_foreign_endpoint'
        $s3Json = [ordered]@{
            format = 'agroai-r2-s3-credentials'; version = 1; account_id = $account; bucket = $Bucket
            endpoint = $uri.GetLeftPart([UriPartial]::Authority)
            access_key_id = $access; secret_access_key = $secret
        } | ConvertTo-Json -Compress
        $stage = New-R2PrivateStage $parent
        Write-R2PrivateText (Join-Path $stage 's3-credentials.dpapi') (Protect-R2Text $s3Json)
        if ($token.Length -gt 0) {
            $tokenJson = [ordered]@{
                format = 'agroai-cloudflare-api-token'; version = 1; account_id = $account; bucket = $Bucket; api_token = $token
            } | ConvertTo-Json -Compress
            Write-R2PrivateText (Join-Path $stage 'cloudflare-token.dpapi') (Protect-R2Text $tokenJson)
        }
        Write-R2PrivateText (Join-Path $stage 'README.txt') @'
AgroAI R2 credentials: Windows DPAPI CurrentUser + user-only ACL.
s3-credentials.dpapi contains account/bucket/endpoint/S3 key pair.
cloudflare-token.dpapi, if present, is an operator-only token, NOT restic runtime config.
These files need this Windows user/profile to decrypt. They cannot be used directly on Pi.
Do not upload them to Git, chat, public storage, or the backup repository.
No restic repository/password or backup schedule has been created.
Keep this Windows profile until credentials are safely transferred to Pi over SSH.
S3 access has NOT been checked over the network by this script.
'@
        # Directory.Move refuses an existing target; no credentials are written over user data.
        [System.IO.Directory]::Move($stage, $full)
        $stage = $null
        Assert-R2PrivateAcl $full
        foreach ($name in @('s3-credentials.dpapi', 'cloudflare-token.dpapi', 'README.txt')) {
            $file = Join-Path $full $name
            if ([System.IO.File]::Exists($file)) { Assert-R2PrivateAcl $file }
        }
        return $full
    } finally {
        $account = $access = $secret = $url = $token = $s3Json = $tokenJson = $null
        if ($null -ne $stage -and [System.IO.Directory]::Exists($stage)) {
            # Only fixed names in the private staging directory created by THIS invocation.
            foreach ($name in @('s3-credentials.dpapi', 'cloudflare-token.dpapi', 'README.txt')) {
                $file = Join-Path $stage $name
                if ([System.IO.File]::Exists($file)) { [System.IO.File]::Delete($file) }
            }
            [System.IO.Directory]::Delete($stage, $false)
        }
    }
}

function Invoke-R2CredentialPrompt {
    param([string]$Path, [string]$Bucket)
    [void](Get-R2LocalSid)
    $full = Assert-R2LocalPath $Path
    Assert-R2Condition (-not (Test-Path -LiteralPath $full)) 'r2_destination_exists'
    $parent = [System.IO.Path]::GetDirectoryName($full)
    if (-not [System.IO.Directory]::Exists($parent)) {
        # Bootstrap ONLY the default secrets parent; never recursively create arbitrary paths.
        $defaultParent = [System.IO.Path]::GetFullPath((Join-Path $HOME '.agroai-secrets'))
        Assert-R2Condition ($parent -eq $defaultParent) 'r2_parent_required'
        $newParent = New-R2PrivateStage ([System.IO.Path]::GetDirectoryName($parent))
        try { [System.IO.Directory]::Move($newParent, $parent) }
        finally {
            if ([System.IO.Directory]::Exists($newParent)) { [System.IO.Directory]::Delete($newParent, $false) }
        }
    }
    Write-Host 'LOCAL SAVE ONLY. No upload, no restic setup, no cloud permission changes.'
    Write-Host "Bucket: $Bucket"
    Write-Host 'Paste ONE field per prompt. Input is hidden; press Enter after each value.'
    Write-Host 'Paste the S3 endpoint itself, without the bucket path.'
    $account = $access = $secret = $endpointValue = $token = $null
    try {
        $account = Read-Host 'Account ID' -AsSecureString
        $access = Read-Host 'Access Key ID' -AsSecureString
        $secret = Read-Host 'Secret Access Key' -AsSecureString
        $endpointValue = Read-Host 'S3 API endpoint (https://...)' -AsSecureString
        $token = Read-Host 'Your API Token (optional; Enter to skip)' -AsSecureString
        $saved = Save-R2CredentialSet -Path $full -Bucket $Bucket -AccountId $account -AccessKeyId $access `
            -SecretAccessKey $secret -Endpoint $endpointValue -ApiToken $token
        Write-Host 'SAVED: encrypted with Windows DPAPI; file ACLs verified for your Windows user.'
        Write-Host "Vault: $saved"
        Write-Host 'Keep your Windows profile. Pi transfer and R2 access verification are separate next steps.'
    } finally {
        foreach ($value in @($account, $access, $secret, $endpointValue, $token)) {
            if ($null -ne $value) { $value.Dispose() }
        }
    }
}

if ($MyInvocation.InvocationName -ne '.') {
    $ErrorActionPreference = 'Stop'
    try { Invoke-R2CredentialPrompt -Path $Destination -Bucket $BucketName }
    catch {
        # Never print arbitrary exception/provider messages that might contain pasted input.
        $code = 'r2_save_failed'
        if ($_.Exception.Message -cmatch '^r2_[a-z_]+$') { $code = $_.Exception.Message }
        [Console]::Error.WriteLine("NOT SAVED OR INCOMPLETE: $code. Do not paste secrets into chat.")
        exit 1
    }
}
