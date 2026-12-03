param([switch]$Show)
$ErrorActionPreference = 'Stop'
# Use the built-in modules for the PowerShell runtime that is actually running.
$env:PSModulePath = [IO.Path]::Combine($PSHOME, 'Modules')
Set-Location -LiteralPath $PSScriptRoot
$dir = Join-Path $PSScriptRoot '.demo'
$vault = Join-Path $dir 'initial-logins.xml'
$accounts = 'admin','manager','operator'

if (-not $Show) {
    $folder = [IO.Directory]::CreateDirectory($dir)
    if ($folder.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw '数据目录必须是项目下的本机目录。' }
    $access = [Security.AccessControl.AccessControlSections]::Access
    $acl = [Security.AccessControl.DirectorySecurity]::new($dir, $access)
    $previousRules = $acl.GetSecurityDescriptorSddlForm($access)
    $acl.SetAccessRuleProtection($true, $false)
    foreach ($rule in @($acl.Access)) { $null = $acl.RemoveAccessRuleSpecific($rule) }
    $userSid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $systemSid = [Security.Principal.SecurityIdentifier]::new('S-1-5-18')
    $adminsSid = [Security.Principal.SecurityIdentifier]::new('S-1-5-32-544')
    foreach ($sid in $userSid, $systemSid, $adminsSid) {
        $rule = [Security.AccessControl.FileSystemAccessRule]::new($sid, 'FullControl',
            'ContainerInherit, ObjectInherit', 'None', 'Allow')
        $acl.AddAccessRule($rule)
    }
    if ($previousRules -ne $acl.GetSecurityDescriptorSddlForm($access)) {
        if ($PSVersionTable.PSEdition -eq 'Core') {
            [IO.FileSystemAclExtensions]::SetAccessControl($folder, $acl)
        } else {
            $folder.SetAccessControl($acl)
        }
    }
}

if (-not (Test-Path -LiteralPath $vault)) {
    if ($Show) { throw '请先启动系统，生成本机初始口令。' }
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $temporary = Join-Path $dir ([IO.Path]::GetRandomFileName())
    try {
        $records = foreach ($account in $accounts) {
            $bytes = New-Object byte[] 24
            $rng.GetBytes($bytes)
            $secret = ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
            [PSCredential]::new($account, $secret)
        }
        $records | Export-Clixml -LiteralPath $temporary
        try { [IO.File]::Move($temporary, $vault) }
        catch [IO.IOException] { if (-not (Test-Path -LiteralPath $vault)) { throw } }
    } finally {
        $rng.Dispose()
        if (Test-Path -LiteralPath $temporary) { [IO.File]::Delete($temporary) }
    }
}

$records = @(Import-Clixml -LiteralPath $vault)
if ($Show) {
    $account = Read-Host '请输入要查看的账号（admin、manager 或 operator）'
    $record = $records | Where-Object UserName -CEQ $account
    if (-not $record) { throw '账号不存在。' }
    Write-Host ('初始口令：' + $record.GetNetworkCredential().Password)
    Write-Host '首次改密后，请使用您自己设置的密码。'
    return
}

foreach ($record in $records) {
    if ($accounts -cnotcontains $record.UserName) { throw '账号凭据文件格式无效。' }
    [Environment]::SetEnvironmentVariable('FIXTURE_INITIAL_' + $record.UserName.ToUpperInvariant(), $record.GetNetworkCredential().Password, 'Process')
}
try {
    & java -jar 'target/fixture-demo-0.1.0.jar'
    exit $LASTEXITCODE
} finally {
    foreach ($account in $accounts) {
        [Environment]::SetEnvironmentVariable('FIXTURE_INITIAL_' + $account.ToUpperInvariant(), $null, 'Process')
    }
}
