#!/usr/bin/env bash
set -Eeuo pipefail
umask 027

readonly MAIN_ENV=/etc/sec-alert-platform.env
readonly UPGRADE_ENV=/etc/sec-alert-platform/upgrade.env
readonly RUNNER=/usr/libexec/sec-alert-platform/upgrade_runner.py
readonly QUEUE_DIR=/var/lib/sec-alert-platform/maintenance/upgrade/jobs
readonly PACKAGE_DIR=/var/lib/sec-alert-platform/maintenance/upgrade/packages
readonly STATE_DIR=/var/lib/sec-alert-updater/state
readonly WORK_DIR=/var/lib/sec-alert-updater/work
readonly BACKUP_DIR=/var/lib/sec-alert-updater/database-backups
readonly -a UPDATER_UNITS=(
  /etc/systemd/system/security-alert-platform.service
  /etc/systemd/system/security-alert-updater.service
  /etc/systemd/system/security-alert-updater.path
  /etc/systemd/system/security-alert-updater-heartbeat.service
  /etc/systemd/system/security-alert-updater-heartbeat.timer
)
readonly -a PINNED_UPGRADE_ENV=(
  'Environment=UPGRADE_QUEUE_DIR=/var/lib/sec-alert-platform/maintenance/upgrade/jobs'
  'Environment=UPGRADE_PACKAGE_DIR=/var/lib/sec-alert-platform/maintenance/upgrade/packages'
  'Environment=UPGRADE_STATE_DIR=/var/lib/sec-alert-updater/state'
  'Environment=UPGRADE_WORK_DIR=/var/lib/sec-alert-updater/work'
  'Environment=UPGRADE_INSTALL_ROOT=/opt/sec-alert-platform'
  'Environment=UPGRADE_RELEASES_DIR=/opt/sec-alert-platform/releases'
  'Environment=UPGRADE_PUBLIC_KEY=/etc/sec-alert-platform/upgrade-public.pem'
  'Environment=UPGRADE_SERVICE_NAME=security-alert-platform.service'
)

usage() {
  cat <<'EOF'
Usage: sudo preflight_linux.sh --https-url https://host.example/api/v1/health

This performs Linux host validation only. It does not install releases, start
the watcher, alter systemd/Nginx configuration, or run a database backup.
EOF
}

fail() {
  echo "preflight failed: $*" >&2
  exit 1
}

require_executable() {
  local executable=$1
  [[ -x ${executable} ]] || fail "required executable is unavailable: ${executable}"
}

check_root_file() {
  local path=$1 label=$2
  [[ -e ${path} && ! -L ${path} && -f ${path} ]] || fail "${label} must exist as a regular, non-symlink file: ${path}"
  [[ $(/usr/bin/stat -c '%U:%G' -- "${path}") == root:root ]] || fail "${label} must be owned by root:root: ${path}"
  case $(/usr/bin/stat -c '%a' -- "${path}") in
    600|640) ;;
    *) fail "${label} must have documented mode 0600 or 0640: ${path}" ;;
  esac
}

check_directory() {
  local path=$1 owner=$2 mode=$3
  [[ -e ${path} && ! -L ${path} && -d ${path} ]] || fail "required directory is missing, unsafe, or not a directory: ${path}"
  [[ $(/usr/bin/stat -c '%U:%G' -- "${path}") == "${owner}" ]] || fail "directory owner must be ${owner}: ${path}"
  [[ $(/usr/bin/stat -c '%a' -- "${path}") == "${mode}" ]] || fail "directory mode must be ${mode}: ${path}"
  if /usr/bin/find "${path}" -maxdepth 0 -perm /022 -print -quit | /usr/bin/grep -q .; then
    fail "directory must not be group/world writable: ${path}"
  fi
}

check_root_executable() {
  local path=$1
  [[ -e ${path} && ! -L ${path} && -f ${path} && -x ${path} ]] || fail "root runner is missing, unsafe, or not executable: ${path}"
  [[ $(/usr/bin/stat -c '%U:%G' -- "${path}") == root:root ]] || fail "root runner must be owned by root:root: ${path}"
  if /usr/bin/find "${path}" -maxdepth 0 -perm /022 -print -quit | /usr/bin/grep -q .; then
    fail "root runner must not be group/world writable: ${path}"
  fi
}

check_unit_pins() {
  local unit=$1 content pinned pin_line last_env_line
  content=$(/usr/bin/systemctl cat "${unit}") || fail "unable to inspect systemd unit: ${unit}"
  [[ ${content} == *'User=root'* && ${content} == *'Group=root'* ]] || fail "root runner unit must run as root: ${unit}"
  [[ ${content} == *'EnvironmentFile=-/etc/sec-alert-platform.env'* ]] || fail "root runner unit must load the main environment before pinned values: ${unit}"
  [[ ${content} == *'EnvironmentFile=-/etc/sec-alert-platform/upgrade.env'* ]] || fail "root runner unit must load the upgrade environment before pinned values: ${unit}"
  [[ ${content} == *'ExecStart=/usr/bin/python3 /usr/libexec/sec-alert-platform/upgrade_runner.py'* ]] || fail "root runner command is not pinned: ${unit}"
  last_env_line=$(printf '%s\n' "${content}" | /usr/bin/grep -n '^EnvironmentFile=' | /usr/bin/tail -n 1 | /usr/bin/cut -d: -f1)
  [[ -n ${last_env_line} ]] || fail "root runner unit has no environment files: ${unit}"
  for pinned in "${PINNED_UPGRADE_ENV[@]}"; do
    pin_line=$(printf '%s\n' "${content}" | /usr/bin/grep -n -F "${pinned}" | /usr/bin/head -n 1 | /usr/bin/cut -d: -f1)
    [[ -n ${pin_line} && ${pin_line} -gt ${last_env_line} ]] || fail "application environment can override a fixed upgrade value in ${unit}: ${pinned}"
  done
}

HTTPS_URL=''
while [[ $# -gt 0 ]]; do
  case $1 in
    --https-url) HTTPS_URL=${2:?missing HTTPS URL}; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) fail "unknown option: $1" ;;
  esac
done

[[ ${EUID} -eq 0 ]] || fail 'preflight_linux.sh must run as root'
[[ ${HTTPS_URL} =~ ^https:// ]] || fail '--https-url must use HTTPS'

for executable in /usr/bin/systemd-analyze /usr/bin/systemctl /usr/sbin/nginx /usr/bin/curl /usr/bin/stat /usr/bin/find /usr/bin/grep /usr/bin/mysqldump /usr/bin/mysql /usr/sbin/runuser; do
  require_executable "${executable}"
done

check_root_file "${MAIN_ENV}" 'main environment'
check_root_file "${UPGRADE_ENV}" 'upgrade environment'
check_root_executable "${RUNNER}"
check_directory "${QUEUE_DIR}" sec-alert:sec-alert 750
check_directory "${PACKAGE_DIR}" sec-alert:sec-alert 750
check_directory "${STATE_DIR}" root:root 700
check_directory "${WORK_DIR}" root:root 700
check_directory "${BACKUP_DIR}" root:root 700

id sec-alert >/dev/null 2>&1 || fail "required service user is unavailable: sec-alert"
/usr/sbin/runuser -u sec-alert -- test -r "${QUEUE_DIR}" -a -w "${QUEUE_DIR}" || fail "sec-alert cannot read/write queue directory: ${QUEUE_DIR}"
/usr/sbin/runuser -u sec-alert -- test -r "${PACKAGE_DIR}" -a -w "${PACKAGE_DIR}" || fail "sec-alert cannot read/write package directory: ${PACKAGE_DIR}"

/usr/bin/systemd-analyze verify "${UPDATER_UNITS[@]}"
/usr/sbin/nginx -t
check_unit_pins security-alert-updater.service
check_unit_pins security-alert-updater-heartbeat.service

for mysql_key in MYSQL_HOST MYSQL_PORT MYSQL_DATABASE MYSQL_USER MYSQL_PASSWORD; do
  /usr/bin/grep -qE "^${mysql_key}=" "${MAIN_ENV}" || fail "main environment is missing MySQL dump/restore prerequisite: ${mysql_key}"
done
check_root_executable /usr/bin/mysqldump
check_root_executable /usr/bin/mysql

/usr/bin/curl --fail --silent --show-error --proto '=https' --max-time 10 --output /dev/null "${HTTPS_URL}"
echo "preflight passed: systemd, Nginx, HTTPS, trust boundaries, service permissions, root runner, and MySQL dump/restore prerequisites are ready."
