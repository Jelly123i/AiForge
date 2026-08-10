$ErrorActionPreference = 'Stop'

$installer = Get-Content -Raw (Join-Path $PSScriptRoot 'install_updater.sh')
$preflightPath = Join-Path $PSScriptRoot 'preflight_linux.sh'
$readme = Get-Content -Raw (Join-Path $PSScriptRoot 'README.md')
$upgradeEnvTemplate = Get-Content -Raw (Join-Path $PSScriptRoot 'upgrade.env.example')
$updaterUnit = Get-Content -Raw (Join-Path $PSScriptRoot '..\systemd\security-alert-updater.service')
$heartbeatUnit = Get-Content -Raw (Join-Path $PSScriptRoot '..\systemd\security-alert-updater-heartbeat.service')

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
Assert-NotContains $readme '--activate' 'First-install documentation must not advertise the removed installer option.'
Assert-NotContains $readme '仅在文件不存在时' 'First-install documentation must not claim that the installer creates upgrade.env.'
Assert-Contains $readme 'sudo install -d -o root -g root -m 0755 /etc/sec-alert-platform' 'First-install documentation must require root-owned environment files before installation.'
Assert-Contains $readme 'sudo systemctl enable --now security-alert-updater.path' 'Documentation must provide the explicit watcher enable command.'
Assert-Contains $readme 'sudo systemctl enable --now security-alert-updater-heartbeat.timer' 'Documentation must provide the explicit heartbeat timer enable command.'
Assert-Contains $readme '/api/v1/system/maintenance/upgrade/capabilities' 'Documentation must close the loop with the authenticated application capability check.'
foreach ($pinnedKey in @(
    'UPGRADE_QUEUE_DIR=', 'UPGRADE_PACKAGE_DIR=', 'UPGRADE_STATE_DIR=',
    'UPGRADE_WORK_DIR=', 'UPGRADE_INSTALL_ROOT=', 'UPGRADE_RELEASES_DIR=',
    'UPGRADE_PUBLIC_KEY=', 'UPGRADE_LOCK_FILE=', 'UPGRADE_START_TOKEN=',
    'UPGRADE_TRAFFIC_BLOCK_FILE=', 'UPGRADE_AUDIT_LOG=', 'UPGRADE_VERSION_FILE=',
    'UPGRADE_HEARTBEAT_FILE=', 'UPGRADE_DATABASE_BACKUP_DIR=', 'UPGRADE_SERVICE_NAME='
)) {
    Assert-NotContains $upgradeEnvTemplate $pinnedKey 'The root-owned environment template must not redefine a unit-pinned value.'
}
Assert-NotContains $updaterUnit 'later assignments win' 'Unit comments must not rely on environment-file precedence.'
Assert-NotContains $heartbeatUnit 'critical paths last' 'Unit comments must not rely on environment-file precedence.'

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
    'systemctl show',
    'systemctl show --property=User --value "${unit}"',
    'EnvironmentFiles',
    'ExecStart',
    'check_environment_files',
    'check_exec_start',
    'unexpected effective environment-file entry',
    'multiple effective setting values',
    'must not define pinned upgrade key',
    'Environment=UPGRADE_LOCK_FILE=/run/sec-alert-updater/upgrade.lock',
    'Environment=UPGRADE_DATABASE_BACKUP_DIR=/var/lib/sec-alert-updater/database-backups',
    'multiple effective setting',
    'MYSQL_PORT must be a decimal port in range 1-65535',
    'MYSQL_HOST=$(read_env_value MYSQL_HOST)',
    'MYSQL_PORT=$(read_env_value MYSQL_PORT)',
    'must have exactly one assignment',
    'value=${value:1:${#value}-2}',
    'sudo systemctl enable --now security-alert-updater.path',
    'sudo systemctl enable --now security-alert-updater-heartbeat.timer'
)) {
    Assert-Contains $preflight $requiredCheck "Linux preflight must cover the required trust or readiness check."
}
Assert-NotContains $preflight 'systemctl cat' 'Preflight must inspect systemd effective properties, not only unit text.'

Write-Host 'Static Linux preflight assertions passed.'
