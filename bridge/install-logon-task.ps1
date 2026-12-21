param(
    [Parameter(Mandatory=$true)][string]$Distro,
    [Parameter(Mandatory=$true)][string]$LinuxUser,
    [Parameter(Mandatory=$true)][string]$RepoPath,
    [Parameter(Mandatory=$true)][string]$HerdrHome,
    [ValidateRange(1024,65535)][int]$Port = 18765,
    [switch]$EnableApprovals,
    [switch]$EnableTerminalView,
    [switch]$EnableActivityEvents
)
$ErrorActionPreference = 'Stop'
$name = 'Engineering Ops Mobile Bridge'
if (Get-ScheduledTask -TaskName $name -ErrorAction SilentlyContinue) {
    throw 'Task already exists. Review it before replacing it.'
}
if ($LinuxUser -eq 'root' -or -not $RepoPath.StartsWith('/') -or -not $HerdrHome.StartsWith('/')) {
    throw 'Use the existing non-root WSL user and absolute Linux paths.'
}
# Only literal arguments to wsl.exe; no generated shell commands.
function Quote-Argument([string]$value) {
    if ($value -match '["\\\r\n]' -or [string]::IsNullOrWhiteSpace($value)) { throw 'Invalid task argument.' }
    return '"' + $value + '"'
}
$parts = @('--distribution', $Distro, '--user', $LinuxUser, '--exec', '/bin/bash',
          ($RepoPath.TrimEnd('/') + '/bridge/run-supervised.sh'), '--home', $HerdrHome, '--windows-core', '--port', "$Port")
if ($EnableApprovals) { $parts += '--enable-approvals' }
if ($EnableTerminalView) { $parts += '--enable-terminal-view' }
if ($EnableActivityEvents) { $parts += '--enable-activity-events' }
$arguments = ($parts | ForEach-Object { Quote-Argument $_ }) -join ' '
$who = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
$action = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\wsl.exe" -Argument $arguments
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $who
$principal = New-ScheduledTaskPrincipal -UserId $who -LogonType Interactive -RunLevel Limited
$settings = New-ScheduledTaskSettingsSet -MultipleInstances IgnoreNew -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1)
Register-ScheduledTask -TaskName $name -Action $action -Trigger $trigger -Principal $principal -Settings $settings | Out-Null
Write-Output 'Task registered for your Windows sign-in. Stop any manually running bridge before starting it.'
