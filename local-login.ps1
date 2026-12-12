param([switch]$Show, [switch]$Empty)
$ErrorActionPreference = 'Stop'
# 使用当前 PowerShell 自带的模块。
$env:PSModulePath = [IO.Path]::Combine($PSHOME, 'Modules')
Set-Location -LiteralPath $PSScriptRoot
$folderName = if ($Empty) { '.workshop' } else { '.demo' }
$dir = Join-Path $PSScriptRoot $folderName
$vault = Join-Path $dir 'initial-logins.xml'
$accounts = if ($Empty) { @('admin') } else { @('admin','manager','operator') }

function Find-JavaRuntime {
    $jdkDirectory = Join-Path $env:USERPROFILE '.jdks'
    $candidates = @(
        if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' }
        Get-Command java.exe -CommandType Application -All -ErrorAction SilentlyContinue | ForEach-Object Source
        if (Test-Path -LiteralPath $jdkDirectory) {
            Get-ChildItem -LiteralPath $jdkDirectory -Directory | Sort-Object LastWriteTime -Descending |
                ForEach-Object { Join-Path $_.FullName 'bin\java.exe' }
        }
    )
    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if (-not (Test-Path -LiteralPath $candidate -PathType Leaf)) { continue }
        try {
            $version = @(& $candidate --version 2>$null)
            if ($LASTEXITCODE -eq 0 -and $version.Count -gt 0 -and $version[0] -match '^(?:java|openjdk)\s+(\d+)' -and [int]$Matches[1] -ge 17) {
                return $candidate
            }
        } catch { continue }
    }
    throw '未找到可运行的 Java 17 或更高版本。请将 JAVA_HOME 指向已安装的 JDK。'
}

if (-not $Show) {
    $javaExecutable = Find-JavaRuntime
    $folder = [IO.Directory]::CreateDirectory($dir)
    if ($folder.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw '数据目录必须是项目下的本机目录。' }
    $access = [Security.AccessControl.AccessControlSections]::Access
    $acl = [Security.AccessControl.DirectorySecurity]::new($dir, $access)
    $previousRules = $acl.GetSecurityDescriptorSddlForm($access)
    $acl.SetAccessRuleProtection($true, $false)
    foreach ($rule in $acl.GetAccessRules($true, $false, [Security.Principal.SecurityIdentifier])) {
        $acl.RemoveAccessRuleSpecific($rule)
    }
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
    $account = if ($Empty) { 'admin' } else { Read-Host '请输入要查看的账号（admin、manager 或 operator）' }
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
    $mode = if ($Empty) { 'empty' } else { 'demo' }
    $port = if ($Empty) { 18762 } else { 18761 }
    $shortcuts = if ($Empty) { 'false' } else { 'true' }
    $cookie = if ($Empty) { 'WORKSHOP_TRIAL' } else { 'JSESSIONID' }
    & $javaExecutable -jar 'target/fixture-demo-0.1.0.jar' '--spring.profiles.active=default' `
        '--server.address=127.0.0.1' "--server.port=$port" "--fixture.bootstrap.mode=$mode" `
        "--spring.datasource.url=jdbc:h2:file:./$folderName/fixtures;MODE=MySQL;DATABASE_TO_LOWER=TRUE" `
        "--fixture.login.demo.shortcuts=$shortcuts" "--server.servlet.session.cookie.name=$cookie"
    exit $LASTEXITCODE
} finally {
    foreach ($account in $accounts) {
        [Environment]::SetEnvironmentVariable('FIXTURE_INITIAL_' + $account.ToUpperInvariant(), $null, 'Process')
    }
}
