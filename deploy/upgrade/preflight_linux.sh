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
readonly MYSQLDUMP=/usr/bin/mysqldump
readonly MYSQL=/usr/bin/mysql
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
  'Environment=UPGRADE_LOCK_FILE=/run/sec-alert-updater/upgrade.lock'
  'Environment=UPGRADE_START_TOKEN=/run/sec-alert-updater/platform-start.token'
  'Environment=UPGRADE_TRAFFIC_BLOCK_FILE=/var/lib/sec-alert-upgrade-gate/traffic-block'
  'Environment=UPGRADE_AUDIT_LOG=/var/log/sec-alert-updater/audit.jsonl'
  'Environment=UPGRADE_VERSION_FILE=/var/lib/sec-alert-platform/maintenance/upgrade/installed-version.json'
  'Environment=UPGRADE_HEARTBEAT_FILE=/var/lib/sec-alert-platform/maintenance/upgrade/runner-heartbeat.json'
  'Environment=UPGRADE_DATABASE_BACKUP_DIR=/var/lib/sec-alert-updater/database-backups'
  'Environment=UPGRADE_SERVICE_NAME=security-alert-platform.service'
)
readonly -a PINNED_UPGRADE_KEYS=(
  UPGRADE_QUEUE_DIR
  UPGRADE_PACKAGE_DIR
  UPGRADE_STATE_DIR
  UPGRADE_WORK_DIR
  UPGRADE_INSTALL_ROOT
  UPGRADE_RELEASES_DIR
  UPGRADE_PUBLIC_KEY
  UPGRADE_LOCK_FILE
  UPGRADE_START_TOKEN
  UPGRADE_TRAFFIC_BLOCK_FILE
  UPGRADE_AUDIT_LOG
  UPGRADE_VERSION_FILE
  UPGRADE_HEARTBEAT_FILE
  UPGRADE_DATABASE_BACKUP_DIR
  UPGRADE_SERVICE_NAME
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

trim_whitespace() {
  local value=$1
  value=${value#"${value%%[![:space:]]*}"}
  value=${value%"${value##*[![:space:]]}"}
  printf '%s' "${value}"
}

check_no_pinned_upgrade_keys() {
  local file=$1 key
  for key in "${PINNED_UPGRADE_KEYS[@]}"; do
    if /usr/bin/grep -qE "^[[:space:]]*(export[[:space:]]+)?${key}[[:space:]]*=" "${file}"; then
      fail "environment file must not define pinned upgrade key ${key}: ${file}"
    fi
  done
}

check_environment_files() {
  local environment_files=$1 entry main_count=0 upgrade_count=0
  local -a entries=()
  read -r -a entries <<< "${environment_files}"
  for entry in "${entries[@]}"; do
    case ${entry} in
      "${MAIN_ENV}") ((main_count += 1)) ;;
      "${UPGRADE_ENV}") ((upgrade_count += 1)) ;;
      '(ignore_errors=yes)') ;;
      *) fail "unexpected effective environment-file entry: ${entry}" ;;
    esac
  done
  [[ ${main_count} -eq 1 && ${upgrade_count} -eq 1 ]] || fail 'root runner must have exactly one expected environment-file entry'
}

check_exec_start() {
  local exec_start=$1 expected_args=$2 segment
  local path_count=0 args_count=0
  local -a segments=()
  IFS=';' read -r -a segments <<< "${exec_start}"
  for segment in "${segments[@]}"; do
    segment=${segment#\{}
    segment=${segment%\}}
    segment=$(trim_whitespace "${segment}")
    case ${segment} in
      path=*)
        [[ ${segment} == 'path=/usr/bin/python3' ]] || fail "root runner binary is overridden or unpinned: ${segment}"
        ((path_count += 1))
        ;;
      argv[]=*)
        [[ ${segment} == "argv[]=/usr/bin/python3 ${expected_args}" ]] || fail "root runner arguments are overridden or unpinned: ${segment}"
        ((args_count += 1))
        ;;
    esac
  done
  [[ ${path_count} -eq 1 && ${args_count} -eq 1 ]] || fail 'root runner must have exactly one expected ExecStart path and argv entry'
}

check_effective_environment_setting() {
  local environment=$1 expected=$2 key item matched=''
  local -a settings=()
  key=${expected%%=*}
  read -r -a settings <<< "${environment}"
  for item in "${settings[@]}"; do
    item=${item#\"}
    item=${item%\"}
    [[ ${item} == "${key}="* ]] || continue
    [[ -z ${matched} ]] || fail "multiple effective setting values for ${key}"
    matched=${item}
  done
  [[ ${matched} == "${expected}" ]] || fail "application environment overrides fixed upgrade value: ${expected}"
}

check_unit_effective() {
  local unit=$1 expected_args=$2 user group exec_start environment_files environment pinned
  user=$(/usr/bin/systemctl show --property=User --value "${unit}") || fail "unable to inspect effective systemd user: ${unit}"
  group=$(/usr/bin/systemctl show --property=Group --value "${unit}") || fail "unable to inspect effective systemd group: ${unit}"
  exec_start=$(/usr/bin/systemctl show --property=ExecStart --value "${unit}") || fail "unable to inspect effective systemd command: ${unit}"
  environment_files=$(/usr/bin/systemctl show --property=EnvironmentFiles --value "${unit}") || fail "unable to inspect effective systemd environment files: ${unit}"
  environment=$(/usr/bin/systemctl show --property=Environment --value "${unit}") || fail "unable to inspect effective systemd environment: ${unit}"
  [[ ${user} == root && ${group} == root ]] || fail "root runner unit must effectively run as root: ${unit}"
  check_exec_start "${exec_start}" "${expected_args}"
  check_environment_files "${environment_files}"
  for pinned in "${PINNED_UPGRADE_ENV[@]}"; do
    check_effective_environment_setting "${environment}" "${pinned#Environment=}"
  done
}

read_env_value() {
  local key=$1 line value assignment_count
  assignment_count=$(/usr/bin/grep -cE "^[[:space:]]*${key}[[:space:]]*=" "${MAIN_ENV}" || true)
  [[ ${assignment_count} -eq 1 ]] || fail "${key} must have exactly one assignment"
  line=$(/usr/bin/grep -E "^[[:space:]]*${key}[[:space:]]*=" "${MAIN_ENV}")
  value=$(trim_whitespace "${line#*=}")
  case ${value} in
    \"*\")
      [[ ${#value} -ge 2 && ${value: -1} == '"' ]] || fail "${key} has unbalanced quotes"
      value=${value:1:${#value}-2}
      ;;
    \'*\')
      [[ ${#value} -ge 2 && ${value: -1} == "'" ]] || fail "${key} has unbalanced quotes"
      value=${value:1:${#value}-2}
      ;;
    \"*|\'*|*\"|*\')
      fail "${key} has unbalanced quotes"
      ;;
  esac
  [[ -n ${value//[[:space:]]/} ]] || fail "${key} must not be empty"
  printf '%s' "${value}"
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

for executable in /usr/bin/systemd-analyze /usr/bin/systemctl /usr/sbin/nginx /usr/bin/curl /usr/bin/stat /usr/bin/find /usr/bin/grep "${MYSQLDUMP}" "${MYSQL}" /usr/sbin/runuser; do
  require_executable "${executable}"
done

check_root_file "${MAIN_ENV}" 'main environment'
check_root_file "${UPGRADE_ENV}" 'upgrade environment'
check_no_pinned_upgrade_keys "${MAIN_ENV}"
check_no_pinned_upgrade_keys "${UPGRADE_ENV}"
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
check_unit_effective security-alert-updater.service /usr/libexec/sec-alert-platform/upgrade_runner.py
check_unit_effective security-alert-updater-heartbeat.service '/usr/libexec/sec-alert-platform/upgrade_runner.py --heartbeat'

MYSQL_HOST=$(read_env_value MYSQL_HOST)
MYSQL_PORT=$(read_env_value MYSQL_PORT)
MYSQL_DATABASE=$(read_env_value MYSQL_DATABASE)
MYSQL_USER=$(read_env_value MYSQL_USER)
MYSQL_PASSWORD=$(read_env_value MYSQL_PASSWORD)
[[ ${MYSQL_PORT} =~ ^[0-9]{1,5}$ ]] && (( 10#${MYSQL_PORT} >= 1 && 10#${MYSQL_PORT} <= 65535 )) || fail 'MYSQL_PORT must be a decimal port in range 1-65535'
check_root_executable "${MYSQLDUMP}"
check_root_executable "${MYSQL}"

/usr/bin/curl --fail --silent --show-error --proto '=https' --max-time 10 --output /dev/null "${HTTPS_URL}"
echo "preflight passed: systemd, Nginx, HTTPS, trust boundaries, service permissions, root runner, and MySQL dump/restore prerequisites are ready."
echo "After maintenance approval, enable the verified services:"
echo "  sudo systemctl enable --now security-alert-updater.path"
echo "  sudo systemctl enable --now security-alert-updater-heartbeat.timer"
echo "Then confirm heartbeat freshness through the authenticated /api/v1/system/maintenance/upgrade/capabilities response."
