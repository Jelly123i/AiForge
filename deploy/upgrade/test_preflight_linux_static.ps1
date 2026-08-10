$ErrorActionPreference = 'Stop'

$installer = Get-Content -Raw (Join-Path $PSScriptRoot 'install_updater.sh')
$preflightPath = Join-Path $PSScriptRoot 'preflight_linux.sh'

function Assert-Contains([string]$Text, [string]$Needle, [string]$Message) {
    if (-not $Text.Contains($Needle)) {
        throw "$Message Missing: $Needle"
    }
}

function Assert-NotContains([string]$Text, [string]$Needle, [string]$Message) {
    if ($Text.Contains($Needle)) {
        throw "$Message Unexpected: $Needle"
    }
}

# This catches a regression where the privileged installer accepts a missing or
# application-controlled environment file, which would let root consume unsafe
# configuration. The target preflight has the same host-side trust boundary.
Assert-Contains $installer 'MAIN_ENV=/etc/sec-alert-platform.env' 'Installer must define the main environment path.'
Assert-Contains $installer 'UPGRADE_ENV=/etc/sec-alert-platform/upgrade.env' 'Installer must define the upgrade environment path.'
Assert-Contains $installer 'environment file is required and must be a regular, non-symlink file' 'Installer must reject a missing or symbolic-link upgrade environment.'
Assert-Contains $installer 'main environment is required and must be a regular, non-symlink file' 'Installer must reject a missing or symbolic-link main environment.'
Assert-Contains $installer 'root:root' 'Installer must require root ownership for privileged environment files.'
Assert-Contains $installer 'preflight_linux.sh' 'Installer must deploy the preflight entrypoint with the root runner wiring.'
Assert-NotContains $installer 'systemctl enable --now security-alert-updater.path' 'Installer must not start a production upgrade watcher.'
Assert-NotContains $installer 'systemctl restart security-alert-platform.service' 'Installer must not restart production application services.'

if (-not (Test-Path -LiteralPath $preflightPath -PathType Leaf)) {
    throw "Linux preflight script is missing: $preflightPath"
}

$preflight = Get-Content -Raw $preflightPath
foreach ($requiredCheck in @(
    'systemd-analyze verify',
    'nginx -t',
    'https://',
    'sec-alert',
    '/usr/libexec/sec-alert-platform/upgrade_runner.py',
    '/var/lib/sec-alert-platform/maintenance/upgrade/jobs',
    '/var/lib/sec-alert-platform/maintenance/upgrade/packages',
    '/var/lib/sec-alert-updater/state',
    'mysqldump',
    'mysql',
    'required executable is unavailable:',
    "--proto '=https'",
    'EnvironmentFile=-/etc/sec-alert-platform.env',
    'Environment=UPGRADE_QUEUE_DIR=/var/lib/sec-alert-platform/maintenance/upgrade/jobs'
)) {
    Assert-Contains $preflight $requiredCheck "Linux preflight must cover the required trust or readiness check."
}

Write-Host 'Static Linux preflight assertions passed.'
