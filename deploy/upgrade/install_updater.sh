#!/usr/bin/env bash
set -Eeuo pipefail
umask 027

usage() {
  cat <<'EOF'
Usage:
  sudo ./install_updater.sh --public-key /secure/upgrade-public-key.pem \
    --current-version V1.0.0

Options:
  --public-key PATH       Ed25519 public key deployed to the production host.
  --current-version VER   Version assigned when migrating the legacy layout.
  --legacy-backend PATH   Existing JAR (default: /opt/sec-alert-platform/backend/security-alert-platform.jar).
  --legacy-web PATH       Existing web root (default: /opt/sec-alert-platform/web).

The script never installs or reads a private signing key.
It installs validation and service wiring only; it never starts the updater
watcher or a production upgrade.
EOF
}

if [[ ${EUID} -ne 0 ]]; then
  echo "install_updater.sh must run as root" >&2
  exit 1
fi

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
SYSTEMD_DIR=$(cd -- "${SCRIPT_DIR}/../systemd" && pwd -P)
PUBLIC_KEY=""
CURRENT_VERSION=""
LEGACY_BACKEND=/opt/sec-alert-platform/backend/security-alert-platform.jar
LEGACY_WEB=/opt/sec-alert-platform/web

while [[ $# -gt 0 ]]; do
  case "$1" in
    --public-key) PUBLIC_KEY=${2:?missing public key path}; shift 2 ;;
    --current-version) CURRENT_VERSION=${2:?missing current version}; shift 2 ;;
    --legacy-backend) LEGACY_BACKEND=${2:?missing backend path}; shift 2 ;;
    --legacy-web) LEGACY_WEB=${2:?missing web path}; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
done

if [[ -z ${PUBLIC_KEY} || -z ${CURRENT_VERSION} ]]; then
  usage >&2
  exit 2
fi
if [[ ! ${CURRENT_VERSION} =~ ^V?[0-9]+\.[0-9]+\.[0-9]+(\+[A-Za-z0-9._-]+)?$ ]]; then
  echo "current version must use stable form V?x.y.z with optional +build metadata" >&2
  exit 2
fi
if [[ ! -f ${PUBLIC_KEY} || -L ${PUBLIC_KEY} ]]; then
  echo "public key must be a regular, non-symlink file" >&2
  exit 2
fi
if ! id sec-alert >/dev/null 2>&1; then
  echo "required service account 'sec-alert' does not exist" >&2
  exit 1
fi
for command in /usr/bin/python3 /usr/bin/openssl /usr/bin/systemctl /usr/bin/install; do
  if [[ ! -x ${command} ]]; then
    echo "required executable is missing: ${command}" >&2
    exit 1
  fi
done
if ! /usr/bin/openssl pkey -pubin -in "${PUBLIC_KEY}" -text -noout 2>/dev/null | /usr/bin/grep -qi ED25519; then
  echo "public key is not a valid Ed25519 public key" >&2
  exit 1
fi
if /usr/bin/systemctl is-active --quiet security-alert-platform.service; then
  echo "security-alert-platform.service is active; enter a maintenance window and stop it before installation" >&2
  exit 1
fi

INSTALL_ROOT=/opt/sec-alert-platform
RELEASES=${INSTALL_ROOT}/releases
CURRENT=${INSTALL_ROOT}/current

APP_DIRECTORIES=(
  /var/lib/sec-alert-platform
  /var/lib/sec-alert-platform/maintenance
  /var/lib/sec-alert-platform/maintenance/upgrade
  /var/lib/sec-alert-platform/maintenance/upgrade/packages
  /var/lib/sec-alert-platform/maintenance/upgrade/jobs
  /var/log/sec-alert-platform
)
ROOT_DIRECTORIES=(
  "${INSTALL_ROOT}"
  "${RELEASES}"
  /var/lib/sec-alert-updater
  /var/lib/sec-alert-updater/state
  /var/lib/sec-alert-updater/state/jobs
  /var/lib/sec-alert-updater/work
  /var/lib/sec-alert-updater/database-backups
  /var/lib/sec-alert-upgrade-gate
  /var/log/sec-alert-updater
  /usr/libexec/sec-alert-platform
  /usr/share/doc/sec-alert-updater
  /etc/sec-alert-platform
)

# Do this before every privileged install/copy. In particular, never let an
# application-controlled pre-existing path redirect root through a symlink.
for directory in "${APP_DIRECTORIES[@]}" "${ROOT_DIRECTORIES[@]}"; do
  if [[ -L ${directory} ]]; then
    echo "refusing symbolic-link installation directory: ${directory}" >&2
    exit 1
  fi
  if [[ -e ${directory} && ! -d ${directory} ]]; then
    echo "installation path exists but is not a directory: ${directory}" >&2
    exit 1
  fi
done
for directory in "${ROOT_DIRECTORIES[@]}"; do
  [[ -e ${directory} ]] || continue
  if [[ $(/usr/bin/stat -c '%u' -- "${directory}") != 0 ]]; then
    echo "existing privileged directory must be root-owned: ${directory}" >&2
    exit 1
  fi
  if /usr/bin/find "${directory}" -maxdepth 0 -perm /022 -print -quit | /usr/bin/grep -q .; then
    echo "existing privileged directory must not be group/world writable: ${directory}" >&2
    exit 1
  fi
done

# Validate that a usable current release can exist before changing installed units.
if [[ ! -L ${CURRENT} ]]; then
  if [[ ! -f ${LEGACY_BACKEND} || -L ${LEGACY_BACKEND} ]]; then
    echo "no current link and no safe legacy backend found at ${LEGACY_BACKEND}" >&2
    exit 1
  fi
  if [[ ! -d ${LEGACY_WEB} || -L ${LEGACY_WEB} || ! -f ${LEGACY_WEB}/index.html ]]; then
    echo "no current link and no safe legacy web root found at ${LEGACY_WEB}" >&2
    exit 1
  fi
  if /usr/bin/find "${LEGACY_WEB}" -type l -print -quit | /usr/bin/grep -q .; then
    echo "legacy web root contains symbolic links; refusing privileged migration" >&2
    exit 1
  fi
  if /usr/bin/find "${LEGACY_WEB}" ! -type f ! -type d -print -quit | /usr/bin/grep -q .; then
    echo "legacy web root contains special files; refusing privileged migration" >&2
    exit 1
  fi
fi

/usr/bin/install -d -o root -g root -m 0755 "${INSTALL_ROOT}" "${RELEASES}"
/usr/bin/install -d -o sec-alert -g sec-alert -m 0750 \
  /var/lib/sec-alert-platform \
  /var/lib/sec-alert-platform/maintenance \
  /var/lib/sec-alert-platform/maintenance/upgrade \
  /var/lib/sec-alert-platform/maintenance/upgrade/packages \
  /var/lib/sec-alert-platform/maintenance/upgrade/jobs \
  /var/log/sec-alert-platform
/usr/bin/install -d -o root -g root -m 0700 \
  /var/lib/sec-alert-updater \
  /var/lib/sec-alert-updater/state \
  /var/lib/sec-alert-updater/state/jobs \
  /var/lib/sec-alert-updater/work \
  /var/lib/sec-alert-updater/database-backups
/usr/bin/install -d -o root -g root -m 0755 /var/lib/sec-alert-upgrade-gate
/usr/bin/install -d -o root -g root -m 0750 /var/log/sec-alert-updater
/usr/bin/install -d -o root -g root -m 0755 /usr/libexec/sec-alert-platform
/usr/bin/install -d -o root -g root -m 0755 /usr/share/doc/sec-alert-updater
/usr/bin/install -d -o root -g root -m 0755 /etc/sec-alert-platform

UPGRADE_ENV=/etc/sec-alert-platform/upgrade.env
if [[ ! -e ${UPGRADE_ENV} || -L ${UPGRADE_ENV} || ! -f ${UPGRADE_ENV} ]]; then
  echo "upgrade environment file is required and must be a regular, non-symlink file: ${UPGRADE_ENV}" >&2
  exit 1
fi
UPGRADE_ENV_OWNER=$(/usr/bin/stat -c '%U:%G' -- "${UPGRADE_ENV}")
UPGRADE_ENV_MODE=$(/usr/bin/stat -c '%a' -- "${UPGRADE_ENV}")
if [[ ${UPGRADE_ENV_OWNER} != root:root ]]; then
  echo "upgrade environment must be owned by root:root: ${UPGRADE_ENV}" >&2
  exit 1
fi
case ${UPGRADE_ENV_MODE} in
  600|640) ;;
  *)
    echo "upgrade environment must have documented mode 0600 or 0640: ${UPGRADE_ENV}" >&2
    exit 1
    ;;
esac

# The root updater consumes /etc/sec-alert-platform.env for MySQL settings.
# It must never be redirectable or silently rewritable by a non-root principal.
MAIN_ENV=/etc/sec-alert-platform.env
if [[ ! -e ${MAIN_ENV} || -L ${MAIN_ENV} || ! -f ${MAIN_ENV} ]]; then
  echo "main environment is required and must be a regular, non-symlink file: ${MAIN_ENV}" >&2
  exit 1
fi
MAIN_ENV_OWNER=$(/usr/bin/stat -c '%U:%G' -- "${MAIN_ENV}")
MAIN_ENV_MODE=$(/usr/bin/stat -c '%a' -- "${MAIN_ENV}")
if [[ ${MAIN_ENV_OWNER} != root:root ]]; then
  echo "main environment must be owned by root:root: ${MAIN_ENV}" >&2
  exit 1
fi
case ${MAIN_ENV_MODE} in
  600|640) ;;
  *)
    echo "main environment must have documented mode 0600 or 0640: ${MAIN_ENV}" >&2
    exit 1
    ;;
esac

if [[ ! -L ${CURRENT} ]]; then
  RELEASE_NAME="bootstrap-${CURRENT_VERSION}-$(date -u +%Y%m%d%H%M%S)"
  RELEASE=${RELEASES}/${RELEASE_NAME}
  /usr/bin/install -d -o root -g root -m 0755 "${RELEASE}/backend" "${RELEASE}/web"
  /usr/bin/install -o root -g root -m 0644 "${LEGACY_BACKEND}" "${RELEASE}/backend/security-alert-platform.jar"
  /bin/cp -a --no-preserve=ownership -- "${LEGACY_WEB}/." "${RELEASE}/web/"
  /usr/bin/chown -R root:root "${RELEASE}/web"
  /usr/bin/find "${RELEASE}/web" -type d -exec /usr/bin/chmod 0755 {} +
  /usr/bin/find "${RELEASE}/web" -type f -exec /usr/bin/chmod 0644 {} +
  /usr/bin/python3 - "${RELEASE}/.release-manifest.json" "${CURRENT_VERSION}" <<'PY'
import datetime, hashlib, json, pathlib, sys
output = pathlib.Path(sys.argv[1])
version = sys.argv[2]
jar = output.parent / "backend" / "security-alert-platform.jar"
payload = {
    "schemaVersion": 1,
    "packageId": "bootstrap",
    "version": version,
    "backendSha256": hashlib.sha256(jar.read_bytes()).hexdigest(),
    "webSha256": "legacy-bootstrap-not-available",
    "installedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
}
output.write_text(json.dumps(payload, ensure_ascii=False, sort_keys=True) + "\n", encoding="utf-8")
output.chmod(0o644)
PY
  /bin/ln -s "releases/${RELEASE_NAME}" "${INSTALL_ROOT}/.current.install.tmp"
  /bin/mv -Tf "${INSTALL_ROOT}/.current.install.tmp" "${CURRENT}"
else
  RESOLVED_CURRENT=$(/usr/bin/readlink -f -- "${CURRENT}")
  case "${RESOLVED_CURRENT}" in
    "${RELEASES}"/*) ;;
    *) echo "current link points outside ${RELEASES}" >&2; exit 1 ;;
  esac
fi

/usr/bin/python3 - "${CURRENT}" \
  /var/lib/sec-alert-platform/maintenance/upgrade/installed-version.json \
  /var/lib/sec-alert-updater/state/active-release.json <<'PY'
import datetime, json, os, pathlib, sys, uuid
release = pathlib.Path(sys.argv[1]).resolve(strict=True)
metadata = json.loads((release / ".release-manifest.json").read_text(encoding="utf-8"))
version = metadata.get("version")
if not isinstance(version, str) or not version:
    raise SystemExit("current release metadata has no version")
updated_at = datetime.datetime.now(datetime.timezone.utc).isoformat()
public_output = pathlib.Path(sys.argv[2])
root_output = pathlib.Path(sys.argv[3])
public_payload = {
    "schemaVersion": 1,
    "version": version,
    "release": release.name,
    "jobId": "bootstrap",
    "updatedAt": updated_at,
}
root_payload = {
    "schemaVersion": 1,
    "version": version,
    "release": release.name,
    "activationJobId": "bootstrap",
    "transitionJobId": "bootstrap",
    "activatedAt": updated_at,
    "safeToStart": True,
    "healthVerifiedAt": updated_at,
}
for output, payload, mode in (
    (public_output, public_payload, 0o644),
    (root_output, root_payload, 0o600),
):
    temporary = output.parent / f".{output.name}.{uuid.uuid4().hex}.tmp"
    temporary.write_text(json.dumps(payload, ensure_ascii=False, sort_keys=True) + "\n", encoding="utf-8")
    temporary.chmod(mode)
    with temporary.open("rb") as stream:
        os.fsync(stream.fileno())
    os.replace(temporary, output)
    directory_fd = os.open(output.parent, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(directory_fd)
    finally:
        os.close(directory_fd)
PY

/usr/bin/install -o root -g root -m 0755 "${SCRIPT_DIR}/upgrade_runner.py" \
  /usr/libexec/sec-alert-platform/upgrade_runner.py
/usr/bin/install -o root -g root -m 0755 "${SCRIPT_DIR}/preflight_linux.sh" \
  /usr/libexec/sec-alert-platform/preflight_linux.sh
/usr/bin/install -o root -g root -m 0644 "${PUBLIC_KEY}" \
  /etc/sec-alert-platform/upgrade-public.pem
/usr/bin/install -o root -g root -m 0644 "${SCRIPT_DIR}/README.md" \
  /usr/share/doc/sec-alert-updater/README.md
/usr/bin/install -o root -g root -m 0644 \
  "${SYSTEMD_DIR}/security-alert-platform.service" \
  "${SYSTEMD_DIR}/security-alert-updater.service" \
  "${SYSTEMD_DIR}/security-alert-updater.path" \
  "${SYSTEMD_DIR}/security-alert-updater-heartbeat.service" \
  "${SYSTEMD_DIR}/security-alert-updater-heartbeat.timer" \
  /etc/systemd/system/

/usr/bin/systemctl daemon-reload
if command -v systemd-analyze >/dev/null 2>&1; then
  systemd-analyze verify \
    /etc/systemd/system/security-alert-platform.service \
    /etc/systemd/system/security-alert-updater.service \
    /etc/systemd/system/security-alert-updater.path \
    /etc/systemd/system/security-alert-updater-heartbeat.service \
    /etc/systemd/system/security-alert-updater-heartbeat.timer
fi
if /usr/bin/find /var/lib/sec-alert-platform/maintenance/upgrade/jobs \
  \( -name .ready -o -name .processing \) -print -quit | /usr/bin/grep -q .; then
  echo "queued upgrade markers already exist; inspect/remove or process them before enabling the watcher" >&2
  exit 1
fi
echo "Privileged updater wiring installed. Current release: $(/usr/bin/readlink -f -- "${CURRENT}")"
echo "Run /usr/libexec/sec-alert-platform/preflight_linux.sh --https-url https://HOST/api/v1/health before explicitly enabling the watcher."
echo "The private signing key must remain offline; only the public key was installed."
