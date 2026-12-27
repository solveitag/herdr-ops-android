[CmdletBinding(SupportsShouldProcess=$true, ConfirmImpact="High")]
param(
    [Parameter(Mandatory=$true)][ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_.-]{0,79}$')][string]$Distro,
    [Parameter(Mandatory=$true)][ValidatePattern('^[a-z_][a-z0-9_-]{0,63}$')][string]$LinuxUser,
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
# No execution, policy change or task registration on preview.
if (-not $PSCmdlet.ShouldProcess($name, 'Register limited current-user sign-in task (does not start the bridge now)')) { return }
# Use literal WSL arguments. Validate the selected existing checkout and app
# home, never execute an installation or elevate the Windows account.
$wsl = "$env:SystemRoot\System32\wsl.exe"
& $wsl --distribution $Distro --user $LinuxUser --exec /usr/bin/test -f ($RepoPath.TrimEnd('/') + '/bridge/run-supervised.sh')
if ($LASTEXITCODE -ne 0) { throw 'Reviewed bridge checkout not found in the chosen WSL runtime.' }
& $wsl --distribution $Distro --user $LinuxUser --exec /usr/bin/test -d $HerdrHome
if ($LASTEXITCODE -ne 0) { throw 'Existing Herdr home not found in the chosen WSL runtime.' }

$who = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
$action = New-ScheduledTaskAction -Execute $wsl -Argument $arguments
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $who
$principal = New-ScheduledTaskPrincipal -UserId $who -LogonType Interactive -RunLevel Limited
$settings = New-ScheduledTaskSettingsSet -MultipleInstances IgnoreNew -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1)
Register-ScheduledTask -TaskName $name -Action $action -Trigger $trigger -Principal $principal -Settings $settings | Out-Null
Write-Output 'Task registered for your Windows sign-in; it was not started now.'
Write-Output 'Select Independent / sign-in bridge in the desktop Services setup. Start only provider workers from that console.'
Write-Output 'Before any manual task start or sign-out, finish work and safely stop the previously owned bridge; verify the original listener is gone. Keep endpoint protection enabled.'
