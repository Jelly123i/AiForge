#!/usr/bin/env python3
"""Privileged, fail-closed upgrade runner for the security alert platform.

The web application is intentionally not privileged.  It writes an immutable
package and a request into the queue.  A systemd path unit starts this runner,
which copies the request/package into root-owned storage before validating or
activating anything.
"""

from __future__ import annotations

import base64
import datetime as dt
import fcntl
import hashlib
import json
import os
import platform
import re
import shutil
import stat
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.error
import urllib.request
import uuid
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from typing import Any, BinaryIO


SCHEMA_VERSION = 1
FINAL_STATUSES = {"SUCCEEDED", "FAILED", "ROLLED_BACK", "ROLLBACK_FAILED"}
SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{2,127}$")
SAFE_VERSION = re.compile(r"^V?\d+\.\d+\.\d+(?:\+[A-Za-z0-9._-]+)?$")
SAFE_RELEASE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9.+_-]{0,191}$")
SAFE_SERVICE = re.compile(r"^[A-Za-z0-9_.@-]+\.service$")
PACKAGE_ENTRIES = {
    "manifest.json",
    "manifest.sig",
    "backend/security-alert-platform.jar",
    "web.tar.gz",
}
OPTIONAL_PACKAGE_ENTRIES = {"backend/"}


class UpgradeError(RuntimeError):
    """An expected validation, activation, or rollback failure."""


def utc_now() -> str:
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def env_int(name: str, default: int) -> int:
    raw = os.environ.get(name)
    if raw is None:
        return default
    try:
        value = int(raw)
    except ValueError as exc:
        raise UpgradeError(f"{name} must be an integer") from exc
    if value < 0:
        raise UpgradeError(f"{name} must not be negative")
    return value


def env_bool(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None:
        return default
    normalized = raw.strip().lower()
    if normalized in {"1", "true", "yes", "on"}:
        return True
    if normalized in {"0", "false", "no", "off"}:
        return False
    raise UpgradeError(f"{name} must be true or false")


def normalized_arch(value: str) -> str:
    lowered = value.strip().lower()
    return {
        "amd64": "x86_64",
        "x64": "x86_64",
        "arm64": "aarch64",
    }.get(lowered, lowered)


@dataclass(frozen=True)
class Config:
    queue_dir: Path
    package_dir: Path
    state_dir: Path
    work_dir: Path
    install_root: Path
    releases_dir: Path
    current_link: Path
    previous_link: Path
    public_key: Path
    lock_file: Path
    start_token: Path
    traffic_block_file: Path
    audit_log: Path
    version_file: Path
    heartbeat_file: Path
    service_name: str
    health_urls: tuple[str, ...]
    web_url: str
    health_timeout_seconds: int
    request_timeout_seconds: int
    restart_timeout_seconds: int
    max_package_bytes: int
    max_artifact_bytes: int
    max_web_bytes: int
    max_web_files: int
    reserve_free_bytes: int
    database_backup_enabled: bool
    database_timeout_seconds: int
    database_backup_dir: Path

    @classmethod
    def from_environment(cls) -> "Config":
        queue = Path(os.environ.get(
            "UPGRADE_QUEUE_DIR",
            "/var/lib/sec-alert-platform/maintenance/upgrade/jobs",
        )).absolute()
        install_root = Path(os.environ.get("UPGRADE_INSTALL_ROOT", "/opt/sec-alert-platform")).absolute()
        health_urls = tuple(
            item.strip()
            for item in os.environ.get(
                "UPGRADE_HEALTH_URLS",
                "http://127.0.0.1:8080/api/v1/health,http://127.0.0.1/api/v1/health",
            ).split(",")
            if item.strip()
        )
        service_name = os.environ.get(
            "UPGRADE_SERVICE_NAME", "security-alert-platform.service"
        )
        if not SAFE_SERVICE.fullmatch(service_name):
            raise UpgradeError("UPGRADE_SERVICE_NAME is invalid")
        return cls(
            queue_dir=queue,
            package_dir=Path(os.environ.get(
                "UPGRADE_PACKAGE_DIR", str(queue.parent / "packages")
            )).absolute(),
            state_dir=Path(os.environ.get(
                "UPGRADE_STATE_DIR", "/var/lib/sec-alert-updater/state"
            )).absolute(),
            work_dir=Path(os.environ.get(
                "UPGRADE_WORK_DIR", "/var/lib/sec-alert-updater/work"
            )).absolute(),
            install_root=install_root,
            releases_dir=Path(os.environ.get(
                "UPGRADE_RELEASES_DIR", str(install_root / "releases")
            )).absolute(),
            current_link=install_root / "current",
            previous_link=install_root / "previous",
            public_key=Path(os.environ.get(
                "UPGRADE_PUBLIC_KEY", "/etc/sec-alert-platform/upgrade-public.pem"
            )).absolute(),
            lock_file=Path(os.environ.get(
                "UPGRADE_LOCK_FILE", "/run/sec-alert-updater/upgrade.lock"
            )).absolute(),
            start_token=Path(os.environ.get(
                "UPGRADE_START_TOKEN", "/run/sec-alert-updater/platform-start.token"
            )).absolute(),
            traffic_block_file=Path(os.environ.get(
                "UPGRADE_TRAFFIC_BLOCK_FILE", "/var/lib/sec-alert-upgrade-gate/traffic-block"
            )).absolute(),
            audit_log=Path(os.environ.get(
                "UPGRADE_AUDIT_LOG", "/var/log/sec-alert-updater/audit.jsonl"
            )).absolute(),
            version_file=Path(os.environ.get(
                "UPGRADE_VERSION_FILE", str(queue.parent / "installed-version.json")
            )).absolute(),
            heartbeat_file=Path(os.environ.get(
                "UPGRADE_HEARTBEAT_FILE", str(queue.parent / "runner-heartbeat.json")
            )).absolute(),
            service_name=service_name,
            health_urls=health_urls,
            web_url=os.environ.get("UPGRADE_WEB_URL", "http://127.0.0.1/"),
            health_timeout_seconds=env_int("UPGRADE_HEALTH_TIMEOUT_SECONDS", 120),
            request_timeout_seconds=env_int("UPGRADE_REQUEST_TIMEOUT_SECONDS", 5),
            restart_timeout_seconds=env_int("UPGRADE_RESTART_TIMEOUT_SECONDS", 60),
            max_package_bytes=env_int("UPGRADE_MAX_PACKAGE_BYTES", 2 * 1024**3),
            max_artifact_bytes=env_int("UPGRADE_MAX_ARTIFACT_BYTES", 2 * 1024**3),
            max_web_bytes=env_int("UPGRADE_MAX_WEB_BYTES", 4 * 1024**3),
            max_web_files=env_int("UPGRADE_MAX_WEB_FILES", 100_000),
            reserve_free_bytes=env_int("UPGRADE_RESERVE_FREE_BYTES", 512 * 1024**2),
            database_backup_enabled=env_bool("UPGRADE_DATABASE_BACKUP_ENABLED", False),
            database_timeout_seconds=env_int("UPGRADE_DATABASE_TIMEOUT_SECONDS", 1800),
            database_backup_dir=Path(os.environ.get(
                "UPGRADE_DATABASE_BACKUP_DIR", "/var/lib/sec-alert-updater/database-backups"
            )).absolute(),
        )


@dataclass(frozen=True)
class DatabaseConfig:
    host: str
    port: int
    database: str
    user: str
    password: str
    mysqldump: Path
    mysql: Path


def reject_duplicate_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise UpgradeError(f"duplicate JSON key: {key}")
        result[key] = value
    return result


def parse_json(raw: bytes, label: str) -> dict[str, Any]:
    try:
        value = json.loads(raw.decode("utf-8"), object_pairs_hook=reject_duplicate_keys)
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise UpgradeError(f"{label} is not valid UTF-8 JSON") from exc
    if not isinstance(value, dict):
        raise UpgradeError(f"{label} must be a JSON object")
    return value


def canonical_json(value: dict[str, Any]) -> bytes:
    return (json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n").encode("utf-8")


def sha256_bytes(value: bytes) -> str:
    return hashlib.sha256(value).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def fsync_directory(path: Path) -> None:
    fd = os.open(path, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def jar_database_migration_hashes(path: Path) -> dict[str, str]:
    try:
        with zipfile.ZipFile(path) as archive:
            result: dict[str, str] = {}
            total = 0
            for entry in archive.infolist():
                if (entry.is_dir() or not re.fullmatch(
                    r"BOOT-INF/classes/db/migration/(?:V[^/]+|R__[^/]+)\.sql",
                    entry.filename,
                )):
                    continue
                if entry.filename in result:
                    raise UpgradeError(f"backend JAR has duplicate migration entry: {entry.filename}")
                if entry.file_size < 0 or entry.file_size > 16 * 1024**2:
                    raise UpgradeError(f"backend migration is too large: {entry.filename}")
                total += entry.file_size
                if len(result) >= 1000 or total > 64 * 1024**2:
                    raise UpgradeError("backend JAR contains too many or oversized migrations")
                digest = hashlib.sha256()
                read = 0
                with archive.open(entry, "r") as source:
                    for chunk in iter(lambda: source.read(1024 * 1024), b""):
                        read += len(chunk)
                        if read > entry.file_size:
                            raise UpgradeError(f"migration exceeded declared size: {entry.filename}")
                        digest.update(chunk)
                if read != entry.file_size:
                    raise UpgradeError(f"migration is truncated: {entry.filename}")
                result[entry.filename] = digest.hexdigest()
    except (OSError, zipfile.BadZipFile) as exc:
        raise UpgradeError("backend artifact is not a readable Spring Boot JAR") from exc
    return dict(sorted(result.items()))


def database_migration_changes(
    baseline: dict[str, str],
    candidate: dict[str, str],
) -> list[dict[str, str]]:
    changes: list[dict[str, str]] = []
    for name in sorted(set(baseline) | set(candidate)):
        before = baseline.get(name)
        after = candidate.get(name)
        if before is None:
            changes.append({"action": "ADD", "path": name, "newSha256": str(after)})
        elif after is None:
            changes.append({"action": "DELETE", "path": name, "oldSha256": before})
        elif before != after:
            changes.append({
                "action": "MODIFY", "path": name,
                "oldSha256": before, "newSha256": after,
            })
    return changes


def atomic_write(path: Path, raw: bytes, mode: int = 0o600) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.parent / f".{path.name}.{uuid.uuid4().hex}.tmp"
    try:
        fd = os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, mode)
        try:
            with os.fdopen(fd, "wb", closefd=False) as stream:
                stream.write(raw)
                stream.flush()
                os.fsync(stream.fileno())
        finally:
            os.close(fd)
        os.replace(temp, path)
        fsync_directory(path.parent)
    finally:
        try:
            temp.unlink()
        except FileNotFoundError:
            pass


def atomic_write_at(directory_fd: int, name: str, raw: bytes, mode: int = 0o644) -> None:
    temp_name = f".{name}.{uuid.uuid4().hex}.tmp"
    try:
        fd = os.open(
            temp_name,
            os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
            mode,
            dir_fd=directory_fd,
        )
        try:
            with os.fdopen(fd, "wb", closefd=False) as stream:
                stream.write(raw)
                stream.flush()
                os.fsync(stream.fileno())
        finally:
            os.close(fd)
        os.replace(temp_name, name, src_dir_fd=directory_fd, dst_dir_fd=directory_fd)
        os.fsync(directory_fd)
    finally:
        try:
            os.unlink(temp_name, dir_fd=directory_fd)
        except FileNotFoundError:
            pass


def write_all(fd: int, raw: bytes) -> None:
    view = memoryview(raw)
    while view:
        written = os.write(fd, view)
        if written <= 0:
            raise OSError("short write")
        view = view[written:]


def read_file_at(directory_fd: int, name: str, maximum: int) -> bytes:
    fd = os.open(name, os.O_RDONLY | os.O_NOFOLLOW, dir_fd=directory_fd)
    try:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode):
            raise UpgradeError(f"{name} must be a regular file")
        if info.st_size > maximum:
            raise UpgradeError(f"{name} is too large")
        with os.fdopen(fd, "rb", closefd=False) as stream:
            raw = stream.read(maximum + 1)
            if len(raw) > maximum:
                raise UpgradeError(f"{name} grew beyond the allowed size")
            return raw
    finally:
        os.close(fd)


def safe_unlink_at(directory_fd: int, name: str) -> None:
    try:
        info = os.stat(name, dir_fd=directory_fd, follow_symlinks=False)
    except FileNotFoundError:
        return
    if stat.S_ISDIR(info.st_mode):
        raise UpgradeError(f"queue marker {name} must not be a directory")
    os.unlink(name, dir_fd=directory_fd)
    os.fsync(directory_fd)


def root_owned_private(path: Path, label: str, *, regular: bool = False) -> None:
    info = path.lstat()
    if regular and not stat.S_ISREG(info.st_mode):
        raise UpgradeError(f"{label} must be a regular file")
    if not regular and not stat.S_ISDIR(info.st_mode):
        raise UpgradeError(f"{label} must be a directory")
    if stat.S_ISLNK(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o022:
        raise UpgradeError(f"{label} must be root-owned and not group/world writable")


def validate_manifest(manifest: dict[str, Any], request: dict[str, Any]) -> None:
    required = {
        "schemaVersion",
        "packageId",
        "version",
        "compatibleFrom",
        "backendSha256",
        "webSha256",
        "releaseNotes",
        "databaseMigration",
        "changes",
        "targetOs",
        "targetArch",
        "minFreeSpaceBytes",
    }
    missing = sorted(required - manifest.keys())
    if missing:
        raise UpgradeError(f"manifest is missing fields: {', '.join(missing)}")
    if manifest["schemaVersion"] != SCHEMA_VERSION:
        raise UpgradeError("unsupported manifest schemaVersion")
    package_id = manifest["packageId"]
    version = manifest["version"]
    if not isinstance(package_id, str) or not SAFE_ID.fullmatch(package_id):
        raise UpgradeError("manifest packageId is invalid")
    if not isinstance(version, str) or not SAFE_VERSION.fullmatch(version):
        raise UpgradeError("manifest version is invalid")
    if package_id != request.get("packageId"):
        raise UpgradeError("request and manifest packageId do not match")
    if version != request.get("targetVersion"):
        raise UpgradeError("request and manifest targetVersion do not match")
    compatible = manifest["compatibleFrom"]
    if not isinstance(compatible, list) or not compatible or not all(
        isinstance(item, str) and SAFE_VERSION.fullmatch(item) or item == "*"
        for item in compatible
    ):
        raise UpgradeError("manifest compatibleFrom is invalid")
    current_version = request.get("currentVersion")
    if current_version not in compatible and "*" not in compatible:
        raise UpgradeError(f"package is not compatible with {current_version}")
    for field in ("backendSha256", "webSha256"):
        value = manifest[field]
        if not isinstance(value, str) or not re.fullmatch(r"[0-9a-fA-F]{64}", value):
            raise UpgradeError(f"manifest {field} is invalid")
    notes = manifest["releaseNotes"]
    if not isinstance(notes, str):
        raise UpgradeError("manifest releaseNotes must be a string")
    if len(notes) > 8_000:
        raise UpgradeError("manifest releaseNotes is too large")
    database_migration = manifest["databaseMigration"]
    if not isinstance(database_migration, bool):
        raise UpgradeError("manifest databaseMigration must be a boolean")
    changes = manifest["changes"]
    if not isinstance(changes, list) or not changes or len(changes) > 500:
        raise UpgradeError("manifest changes must contain 1..500 entries")
    for change in changes:
        if not isinstance(change, dict) or set(change) != {"action", "path", "summary"}:
            raise UpgradeError("manifest changes contains an invalid entry")
        action = change["action"]
        path = change["path"]
        summary = change["summary"]
        if action not in {"ADD", "MODIFY", "DELETE"}:
            raise UpgradeError("manifest change action is invalid")
        safe_tar_parts(path)
        if len(path) > 1024:
            raise UpgradeError("manifest change path is too long")
        if not isinstance(summary, str) or not summary.strip() or len(summary) > 500:
            raise UpgradeError("manifest change summary is invalid")
    target_os = manifest["targetOs"]
    target_arch = manifest["targetArch"]
    if not isinstance(target_os, str) or target_os.lower() not in {"linux", "any"}:
        raise UpgradeError("package does not target Linux")
    if not isinstance(target_arch, str) or normalized_arch(target_arch) not in {
        normalized_arch(platform.machine()), "any"
    }:
        raise UpgradeError(f"package does not target {platform.machine()}")
    minimum = manifest["minFreeSpaceBytes"]
    if (not isinstance(minimum, int) or isinstance(minimum, bool) or minimum < 0
            or minimum > 10 * 1024**4):
        raise UpgradeError("manifest minFreeSpaceBytes is invalid")


def validate_request(request: dict[str, Any], job_id: str) -> str:
    if request.get("schemaVersion") != SCHEMA_VERSION:
        raise UpgradeError("unsupported request schemaVersion")
    if request.get("jobId") != job_id:
        raise UpgradeError("request jobId does not match its directory")
    if not SAFE_ID.fullmatch(job_id):
        raise UpgradeError("jobId is invalid")
    request_type = request.get("type")
    if request_type not in {"INSTALL", "ROLLBACK"}:
        raise UpgradeError("request type must be INSTALL or ROLLBACK")
    for field in ("submittedBy", "submittedAt"):
        if not isinstance(request.get(field), str) or not request[field] or len(request[field]) > 256:
            raise UpgradeError(f"request {field} is invalid")
    current_version = request.get("currentVersion", request.get("fromVersion"))
    if not isinstance(current_version, str) or not SAFE_VERSION.fullmatch(current_version):
        raise UpgradeError("request currentVersion is invalid")
    request["currentVersion"] = current_version
    if request_type == "INSTALL":
        for field, pattern in (("packageId", SAFE_ID), ("targetVersion", SAFE_VERSION)):
            value = request.get(field)
            if not isinstance(value, str) or not pattern.fullmatch(value):
                raise UpgradeError(f"request {field} is invalid")
        if not isinstance(request.get("packageFile"), str) or not request["packageFile"]:
            raise UpgradeError("request packageFile is invalid")
        package_sha256 = request.get("packageSha256")
        if not isinstance(package_sha256, str) or not re.fullmatch(r"[0-9a-fA-F]{64}", package_sha256):
            raise UpgradeError("request packageSha256 is invalid")
    else:
        target_job = request.get("targetJobId")
        if not isinstance(target_job, str) or not SAFE_ID.fullmatch(target_job):
            raise UpgradeError("request targetJobId is invalid")
    return request_type


class Reporter:
    def __init__(
        self,
        config: Config,
        job_fd: int,
        job_id: str,
        request: dict[str, Any],
        request_hash: str,
        prior: dict[str, Any] | None = None,
    ) -> None:
        self.config = config
        self.job_fd = job_fd
        self.state_path = config.state_dir / "jobs" / f"{job_id}.json"
        if prior and prior.get("_requestHash") == request_hash:
            self.value = prior
            self.value["status"] = "RUNNING"
            self.value["finishedAt"] = None
        else:
            self.value = {
                "schemaVersion": SCHEMA_VERSION,
                "jobId": job_id,
                "packageId": request.get("packageId"),
                "type": request["type"],
                "phase": "CLAIMED",
                "progress": 1,
                "status": "RUNNING",
                "message": "upgrade request claimed by privileged runner",
                "logs": [],
                "startedAt": utc_now(),
                "finishedAt": None,
                "previousRelease": None,
                "currentRelease": None,
                "_requestHash": request_hash,
            }
        self.persist()

    def persist(self) -> None:
        atomic_write(self.state_path, canonical_json(self.value), 0o600)
        public = {key: value for key, value in self.value.items() if not key.startswith("_")}
        try:
            atomic_write_at(self.job_fd, "status.json", canonical_json(public), 0o644)
        except Exception as exc:
            print(
                f"unable to mirror root job state for {self.value.get('jobId')}: {exc}",
                file=sys.stderr,
                flush=True,
            )

    def update(self, phase: str, progress: int, message: str, **fields: Any) -> None:
        entry = {"time": utc_now(), "phase": phase, "message": message[:2048]}
        logs = list(self.value.get("logs") or [])
        logs.append(entry)
        self.value.update(fields)
        self.value.update({
            "phase": phase,
            "progress": max(0, min(100, progress)),
            "message": message[:2048],
            "logs": logs[-200:],
        })
        self.persist()
        print(json.dumps({"jobId": self.value["jobId"], **entry}, ensure_ascii=False), flush=True)

    def finish(self, status: str, phase: str, message: str, **fields: Any) -> None:
        self.value["status"] = status
        self.value["finishedAt"] = utc_now()
        self.update(phase, 100, message, **fields)


def append_audit(config: Config, event: str, request: dict[str, Any], **details: Any) -> None:
    config.audit_log.parent.mkdir(parents=True, exist_ok=True)
    if config.audit_log.exists() and config.audit_log.is_symlink():
        raise UpgradeError("audit log must not be a symbolic link")
    if config.audit_log.exists():
        info = config.audit_log.stat()
        if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o027:
            raise UpgradeError("audit log must be a root-owned, non-writable-by-others regular file")
    previous = "0" * 64
    if config.audit_log.exists() and config.audit_log.stat().st_size:
        with config.audit_log.open("rb") as stream:
            stream.seek(max(0, config.audit_log.stat().st_size - 64 * 1024))
            lines = [line for line in stream.read().splitlines() if line.strip()]
        if lines:
            try:
                previous = json.loads(lines[-1])["recordHash"]
            except Exception as exc:
                raise UpgradeError("audit log tail is corrupt") from exc
            if not isinstance(previous, str) or not re.fullmatch(r"[0-9a-f]{64}", previous):
                raise UpgradeError("audit log tail hash is invalid")
    record: dict[str, Any] = {
        "time": utc_now(),
        "event": event,
        "jobId": request.get("jobId"),
        "packageId": request.get("packageId"),
        "submittedBy": request.get("submittedBy"),
        "submittedAt": request.get("submittedAt"),
        "prevHash": previous,
        "details": details,
    }
    record["recordHash"] = sha256_bytes(canonical_json(record))
    raw = canonical_json(record)
    fd = os.open(
        config.audit_log,
        os.O_WRONLY | os.O_APPEND | os.O_CREAT | os.O_NOFOLLOW,
        0o640,
    )
    try:
        write_all(fd, raw)
        os.fsync(fd)
    finally:
        os.close(fd)
    fsync_directory(config.audit_log.parent)


def verify_public_key(config: Config) -> None:
    root_owned_private(config.public_key, "upgrade public key", regular=True)
    result = subprocess.run(
        ["/usr/bin/openssl", "pkey", "-pubin", "-in", str(config.public_key), "-text", "-noout"],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        timeout=15,
        check=False,
    )
    if result.returncode != 0 or "ED25519" not in result.stdout.upper():
        raise UpgradeError("upgrade public key is not a valid Ed25519 public key")


def verify_signature(config: Config, manifest_path: Path, signature_path: Path) -> None:
    try:
        encoded = b"".join(signature_path.read_bytes().split())
        signature = base64.b64decode(encoded, validate=True)
    except Exception as exc:
        raise UpgradeError("manifest.sig is not valid Base64") from exc
    if len(signature) != 64:
        raise UpgradeError("manifest.sig is not a 64-byte Ed25519 signature")
    binary_signature = signature_path.with_suffix(".bin")
    binary_signature.write_bytes(signature)
    os.chmod(binary_signature, 0o600)
    result = subprocess.run(
        [
            "/usr/bin/openssl", "pkeyutl", "-verify", "-pubin",
            "-inkey", str(config.public_key), "-rawin",
            "-in", str(manifest_path), "-sigfile", str(binary_signature),
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        timeout=30,
        check=False,
    )
    if result.returncode != 0:
        raise UpgradeError("Ed25519 manifest signature verification failed")


def copy_package(config: Config, request: dict[str, Any], workspace: Path) -> Path:
    package_id = request["packageId"]
    expected = config.package_dir / f"{package_id}.zip"
    requested = Path(request["packageFile"])
    if not requested.is_absolute():
        requested = config.package_dir / requested
    if os.path.normpath(str(requested)) != os.path.normpath(str(expected)):
        raise UpgradeError("request packageFile does not match packageId")
    package_dir_fd = open_directory_nofollow(config.package_dir)
    source_fd = -1
    try:
        source_fd = os.open(
            expected.name,
            os.O_RDONLY | os.O_NOFOLLOW,
            dir_fd=package_dir_fd,
        )
        info = os.fstat(source_fd)
        if not stat.S_ISREG(info.st_mode):
            raise UpgradeError("upgrade package must be a regular file")
        if info.st_size <= 0 or info.st_size > config.max_package_bytes:
            raise UpgradeError("upgrade package size is outside the allowed range")
        if available_bytes(workspace) < info.st_size + config.reserve_free_bytes:
            raise UpgradeError("insufficient root-workspace space to copy the upgrade package")
        destination = workspace / "package.zip"
        destination_fd = os.open(
            destination,
            os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
            0o600,
        )
        copied = 0
        digest = hashlib.sha256()
        try:
            while True:
                chunk = os.read(source_fd, 1024 * 1024)
                if not chunk:
                    break
                copied += len(chunk)
                if copied > config.max_package_bytes:
                    raise UpgradeError("upgrade package grew while it was copied")
                digest.update(chunk)
                write_all(destination_fd, chunk)
            os.fsync(destination_fd)
        finally:
            os.close(destination_fd)
        if copied != info.st_size:
            raise UpgradeError("upgrade package changed while it was copied")
        if digest.hexdigest().lower() != request["packageSha256"].lower():
            raise UpgradeError("upgrade package SHA-256 differs from the administrator-preflighted package")
        return destination
    finally:
        if source_fd >= 0:
            os.close(source_fd)
        os.close(package_dir_fd)


def extract_and_verify_package(
    config: Config,
    package: Path,
    workspace: Path,
    request: dict[str, Any],
    current_backend: Path | None,
) -> tuple[dict[str, Any], Path, Path, list[dict[str, str]]]:
    try:
        archive = zipfile.ZipFile(package)
    except (OSError, zipfile.BadZipFile) as exc:
        raise UpgradeError("upgrade package is not a valid ZIP archive") from exc
    with archive:
        entries = archive.infolist()
        names = [entry.filename for entry in entries]
        if len(names) != len(set(names)):
            raise UpgradeError("upgrade package contains duplicate entries")
        name_set = set(names)
        if not PACKAGE_ENTRIES.issubset(name_set) or not name_set.issubset(
            PACKAGE_ENTRIES | OPTIONAL_PACKAGE_ENTRIES
        ):
            unexpected = sorted(name_set - PACKAGE_ENTRIES - OPTIONAL_PACKAGE_ENTRIES)
            missing = sorted(PACKAGE_ENTRIES - set(names))
            raise UpgradeError(f"upgrade package entries are invalid; missing={missing}, unexpected={unexpected}")
        for entry in entries:
            if entry.flag_bits & 0x1:
                raise UpgradeError("upgrade package contains an encrypted entry")
            if entry.is_dir():
                if entry.filename not in OPTIONAL_PACKAGE_ENTRIES:
                    raise UpgradeError("upgrade package contains an unexpected directory")
                continue
            unix_type = stat.S_IFMT((entry.external_attr >> 16) & 0xFFFF)
            if unix_type not in (0, stat.S_IFREG):
                raise UpgradeError(f"package entry {entry.filename} is not a regular file")
            if entry.file_size < 0 or entry.file_size > config.max_artifact_bytes:
                raise UpgradeError(f"package entry {entry.filename} is too large")
            if entry.compress_size and entry.file_size > max(entry.compress_size * 200, 64 * 1024**2):
                raise UpgradeError(f"package entry {entry.filename} has an unsafe compression ratio")
        info = {entry.filename: entry for entry in entries}
        if info["manifest.json"].file_size > 1024 * 1024:
            raise UpgradeError("manifest.json is too large")
        if info["manifest.sig"].file_size > 4096:
            raise UpgradeError("manifest.sig is too large")

        manifest_path = workspace / "manifest.json"
        signature_path = workspace / "manifest.sig"
        backend_path = workspace / "security-alert-platform.jar"
        web_path = workspace / "web.tar.gz"

        def extract_entry(archive_name: str, destination: Path) -> str:
            digest = hashlib.sha256()
            total = 0
            with archive.open(archive_name, "r") as source, destination.open("xb") as target:
                while True:
                    chunk = source.read(1024 * 1024)
                    if not chunk:
                        break
                    total += len(chunk)
                    if total > info[archive_name].file_size or total > config.max_artifact_bytes:
                        raise UpgradeError(f"package entry {archive_name} exceeded its declared size")
                    digest.update(chunk)
                    target.write(chunk)
                target.flush()
                os.fsync(target.fileno())
            if total != info[archive_name].file_size:
                raise UpgradeError(f"package entry {archive_name} is truncated")
            os.chmod(destination, 0o600)
            return digest.hexdigest()

        # Authenticate the small manifest before spending disk/CPU on payloads.
        extract_entry("manifest.json", manifest_path)
        extract_entry("manifest.sig", signature_path)
        verify_signature(config, manifest_path, signature_path)
        manifest_raw = manifest_path.read_bytes()
        manifest = parse_json(manifest_raw, "manifest.json")
        validate_manifest(manifest, request)

        artifact_bytes = (
            info["backend/security-alert-platform.jar"].file_size
            + info["web.tar.gz"].file_size
        )
        if available_bytes(workspace) < artifact_bytes + config.reserve_free_bytes:
            raise UpgradeError("insufficient root-workspace space to verify package artifacts")
        backend_hash = extract_entry("backend/security-alert-platform.jar", backend_path)
        web_hash = extract_entry("web.tar.gz", web_path)

    if backend_hash.lower() != manifest["backendSha256"].lower():
        raise UpgradeError("backend artifact SHA-256 does not match the signed manifest")
    if web_hash.lower() != manifest["webSha256"].lower():
        raise UpgradeError("web artifact SHA-256 does not match the signed manifest")
    # Compare controlled migrations against the ACTIVE release, not just their
    # presence: historical V*.sql/R__*.sql must not force every later package
    # onto the database-migration path. An unreadable/missing baseline is
    # treated as empty, which conservatively counts every candidate migration
    # as a change.
    baseline: dict[str, str] = {}
    if current_backend is not None and current_backend.is_file():
        baseline = jar_database_migration_hashes(current_backend)
    candidate_migrations = jar_database_migration_hashes(backend_path)
    migration_changes = database_migration_changes(baseline, candidate_migrations)
    if migration_changes and not manifest.get("databaseMigration", False):
        raise UpgradeError(
            "backend JAR changes db/migration V*.sql/R__*.sql relative to the active release "
            "but the signed manifest declares databaseMigration=false"
        )
    return manifest, backend_path, web_path, migration_changes


def safe_tar_parts(name: str) -> tuple[str, ...]:
    if not name or "\\" in name or "\x00" in name:
        raise UpgradeError("web archive contains an invalid path")
    raw_parts = name.split("/")
    if any(part in {"", ".", ".."} for part in raw_parts):
        raise UpgradeError(f"web archive contains an unsafe path: {name}")
    path = PurePosixPath(name)
    if path.is_absolute():
        raise UpgradeError(f"web archive contains an unsafe path: {name}")
    return path.parts


def extract_web_archive(config: Config, archive_path: Path, web_root: Path) -> tuple[int, int]:
    seen: set[tuple[str, ...]] = set()
    total = 0
    count = 0
    web_root.mkdir(parents=True, mode=0o755)
    try:
        archive = tarfile.open(archive_path, mode="r:gz")
    except (OSError, tarfile.TarError) as exc:
        raise UpgradeError("web.tar.gz is invalid") from exc
    with archive:
        for member in archive:
            parts = safe_tar_parts(member.name.rstrip("/"))
            if parts in seen:
                raise UpgradeError(f"web archive contains duplicate path: {member.name}")
            seen.add(parts)
            count += 1
            if count > config.max_web_files:
                raise UpgradeError("web archive contains too many files")
            destination = web_root.joinpath(*parts)
            if member.isdir():
                destination.mkdir(parents=True, exist_ok=True, mode=0o755)
                os.chmod(destination, 0o755)
                continue
            if not member.isfile():
                raise UpgradeError(f"web archive contains a link or special file: {member.name}")
            if member.size < 0 or member.size > config.max_web_bytes:
                raise UpgradeError(f"web file is too large: {member.name}")
            total += member.size
            if total > config.max_web_bytes:
                raise UpgradeError("web archive expands beyond the configured limit")
            if available_bytes(web_root) < member.size + config.reserve_free_bytes:
                raise UpgradeError("insufficient free space while expanding the web archive")
            destination.parent.mkdir(parents=True, exist_ok=True, mode=0o755)
            source = archive.extractfile(member)
            if source is None:
                raise UpgradeError(f"unable to read web file: {member.name}")
            written = 0
            with source, destination.open("xb") as output:
                while True:
                    chunk = source.read(1024 * 1024)
                    if not chunk:
                        break
                    written += len(chunk)
                    if written > member.size:
                        raise UpgradeError(f"web file exceeded declared size: {member.name}")
                    output.write(chunk)
                output.flush()
                os.fsync(output.fileno())
            if written != member.size:
                raise UpgradeError(f"web file is truncated: {member.name}")
            os.chmod(destination, 0o644)
    index = web_root / "index.html"
    if not index.is_file() or index.is_symlink():
        raise UpgradeError("web archive does not contain a regular index.html")
    return count, total


def available_bytes(path: Path) -> int:
    return shutil.disk_usage(path).free


def current_release(config: Config, *, required: bool = True) -> Path | None:
    link = config.current_link
    if not link.exists() and not link.is_symlink():
        if required:
            raise UpgradeError("current release link does not exist")
        return None
    if not link.is_symlink():
        raise UpgradeError("current release must be a symbolic link")
    target = link.resolve(strict=True)
    releases = config.releases_dir.resolve(strict=True)
    if target.parent != releases or not target.is_dir():
        raise UpgradeError("current release points outside the releases directory")
    root_owned_private(target, "current release")
    return target


def release_by_name(config: Config, name: str) -> Path:
    if not SAFE_RELEASE.fullmatch(name):
        raise UpgradeError("release name is invalid")
    release = config.releases_dir / name
    root_owned_private(release, "release")
    if release.resolve(strict=True).parent != config.releases_dir.resolve(strict=True):
        raise UpgradeError("release points outside the releases directory")
    return release


def installed_version(release: Path) -> str | None:
    metadata_path = release / ".release-manifest.json"
    if not metadata_path.is_file() or metadata_path.is_symlink():
        return None
    try:
        value = parse_json(metadata_path.read_bytes(), "installed release manifest")
    except UpgradeError:
        return None
    version = value.get("version")
    return version if isinstance(version, str) else None


def write_installed_version(
    config: Config,
    release: Path,
    activation_job_id: str,
    transition_job_id: str | None = None,
) -> None:
    version = installed_version(release)
    if not version or not SAFE_VERSION.fullmatch(version):
        raise UpgradeError("activated release has no valid installed version metadata")
    transition_job_id = transition_job_id or activation_job_id
    if not SAFE_ID.fullmatch(activation_job_id) or not SAFE_ID.fullmatch(transition_job_id):
        raise UpgradeError("activation lineage contains an invalid job identifier")
    activated_at = utc_now()
    atomic_write(config.state_dir / "active-release.json", canonical_json({
        "schemaVersion": SCHEMA_VERSION,
        "release": release.name,
        "version": version,
        "activationJobId": activation_job_id,
        "transitionJobId": transition_job_id,
        "activatedAt": activated_at,
        "safeToStart": False,
    }), 0o600)
    parent_fd = open_directory_nofollow(config.version_file.parent)
    try:
        atomic_write_at(parent_fd, config.version_file.name, canonical_json({
            "schemaVersion": SCHEMA_VERSION,
            "version": version,
            "release": release.name,
            "jobId": transition_job_id,
            "updatedAt": activated_at,
        }), 0o644)
    finally:
        os.close(parent_fd)


def active_release_state(config: Config) -> dict[str, Any]:
    path = config.state_dir / "active-release.json"
    root_owned_private(path, "active release state", regular=True)
    value = parse_json(path.read_bytes(), "active release state")
    if value.get("schemaVersion") != SCHEMA_VERSION:
        raise UpgradeError("active release state schema is invalid")
    if not isinstance(value.get("release"), str) or not SAFE_RELEASE.fullmatch(value["release"]):
        raise UpgradeError("active release state has an invalid release")
    if not isinstance(value.get("activationJobId"), str) or not SAFE_ID.fullmatch(value["activationJobId"]):
        raise UpgradeError("active release state has an invalid activation job")
    if not isinstance(value.get("transitionJobId"), str) or not SAFE_ID.fullmatch(value["transitionJobId"]):
        raise UpgradeError("active release state has an invalid transition job")
    if not isinstance(value.get("safeToStart"), bool):
        raise UpgradeError("active release state has no safety verdict")
    return value


def mark_active_release_safe(config: Config, transition_job_id: str) -> None:
    value = active_release_state(config)
    active = current_release(config)
    assert active is not None
    if value.get("release") != active.name or value.get("transitionJobId") != transition_job_id:
        raise UpgradeError("refusing to certify stale activation lineage as healthy")
    value["safeToStart"] = True
    value["healthVerifiedAt"] = utc_now()
    atomic_write(config.state_dir / "active-release.json", canonical_json(value), 0o600)


def semver_tuple(value: str) -> tuple[int, int, int] | None:
    match = re.fullmatch(r"[vV]?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?", value)
    if not match:
        return None
    return tuple(int(part) for part in match.groups())


def release_name(version: str, package_id: str) -> str:
    safe_version = re.sub(r"[^A-Za-z0-9.+_-]", "_", version)
    suffix = hashlib.sha256(package_id.encode("utf-8")).hexdigest()[:16]
    return f"{safe_version}--{suffix}"


def prepare_release(
    config: Config,
    manifest: dict[str, Any],
    backend_path: Path,
    web_path: Path,
    workspace: Path,
) -> Path:
    name = release_name(manifest["version"], manifest["packageId"])
    destination = config.releases_dir / name
    if destination.exists():
        root_owned_private(destination, "existing release")
        metadata_path = destination / ".release-manifest.json"
        metadata = parse_json(metadata_path.read_bytes(), "existing release manifest")
        for field in ("packageId", "version", "backendSha256", "webSha256"):
            if metadata.get(field) != manifest.get(field):
                raise UpgradeError("existing release metadata does not match this package")
        if sha256_file(destination / "backend" / "security-alert-platform.jar").lower() != manifest["backendSha256"].lower():
            raise UpgradeError("existing release backend hash is invalid")
        return destination

    required = max(
        int(manifest["minFreeSpaceBytes"]),
        backend_path.stat().st_size + web_path.stat().st_size + config.reserve_free_bytes,
    )
    if available_bytes(config.releases_dir) < required:
        raise UpgradeError(f"insufficient free space; at least {required} bytes are required")

    temp_release = config.releases_dir / f".{name}.{uuid.uuid4().hex}.tmp"
    temp_release.mkdir(mode=0o755)
    try:
        backend_dir = temp_release / "backend"
        backend_dir.mkdir(mode=0o755)
        backend_target = backend_dir / "security-alert-platform.jar"
        with backend_path.open("rb") as source, backend_target.open("xb") as target:
            shutil.copyfileobj(source, target, 1024 * 1024)
            target.flush()
            os.fsync(target.fileno())
        os.chmod(backend_target, 0o644)
        count, expanded = extract_web_archive(config, web_path, temp_release / "web")
        if available_bytes(config.releases_dir) < config.reserve_free_bytes:
            raise UpgradeError("free-space reserve was exhausted while preparing the release")
        metadata = dict(manifest)
        metadata.update({"installedAt": utc_now(), "webFileCount": count, "webExpandedBytes": expanded})
        atomic_write(temp_release / ".release-manifest.json", canonical_json(metadata), 0o644)
        root_owned_private(temp_release, "prepared release")
        for directory, _, _ in os.walk(temp_release, topdown=False, followlinks=False):
            fsync_directory(Path(directory))
        os.rename(temp_release, destination)
        fsync_directory(config.releases_dir)
        return destination
    except Exception:
        if temp_release.exists():
            shutil.rmtree(temp_release)
            fsync_directory(config.releases_dir)
        raise


def switch_link(config: Config, link: Path, release: Path, job_id: str) -> None:
    releases = config.releases_dir.resolve(strict=True)
    target = release.resolve(strict=True)
    if target.parent != releases:
        raise UpgradeError("refusing to activate a release outside the releases directory")
    if link.exists() and not link.is_symlink():
        raise UpgradeError(f"{link} exists but is not a symbolic link")
    temp = config.install_root / f".{link.name}.{job_id}.{uuid.uuid4().hex}.tmp"
    try:
        os.symlink(str(Path("releases") / target.name), temp)
        os.replace(temp, link)
        fsync_directory(config.install_root)
    finally:
        try:
            temp.unlink()
        except FileNotFoundError:
            pass


def authorize_platform_start(config: Config) -> None:
    atomic_write(config.start_token, canonical_json({
        "schemaVersion": SCHEMA_VERSION,
        "issuedAt": utc_now(),
        "nonce": uuid.uuid4().hex,
    }), 0o600)


def clear_platform_start_token(config: Config) -> None:
    try:
        info = config.start_token.lstat()
    except FileNotFoundError:
        return
    if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o077:
        raise UpgradeError("platform start token is not a root-only regular file")
    config.start_token.unlink()
    fsync_directory(config.start_token.parent)


def block_application_traffic(config: Config, request: dict[str, Any], phase: str) -> None:
    path = config.traffic_block_file
    if path.exists() or path.is_symlink():
        root_owned_private(path, "upgrade traffic gate", regular=True)
        existing = parse_json(path.read_bytes(), "upgrade traffic gate")
        if existing.get("jobId") != request.get("jobId"):
            raise UpgradeError(
                "a traffic gate from another failed upgrade is still active; manual recovery is required"
            )
    atomic_write(path, canonical_json({
        "schemaVersion": SCHEMA_VERSION,
        "jobId": request.get("jobId"),
        "type": request.get("type"),
        "phase": phase,
        "blockedAt": utc_now(),
    }), 0o644)


def clear_application_traffic_block(config: Config, request: dict[str, Any]) -> None:
    path = config.traffic_block_file
    try:
        info = path.lstat()
    except FileNotFoundError:
        raise UpgradeError("upgrade traffic gate disappeared before the transaction reached a durable terminal state")
    if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o022:
        raise UpgradeError("upgrade traffic gate is unsafe")
    value = parse_json(path.read_bytes(), "upgrade traffic gate")
    if value.get("jobId") != request.get("jobId"):
        raise UpgradeError("refusing to clear another upgrade job's traffic gate")
    path.unlink()
    fsync_directory(path.parent)


def run_systemctl(config: Config, action: str) -> None:
    if action not in {"start", "stop", "restart", "is-active"}:
        raise UpgradeError("unsupported systemctl action")
    needs_start_authorization = action in {"start", "restart"}
    if needs_start_authorization:
        authorize_platform_start(config)
    try:
        result = subprocess.run(
            ["/usr/bin/systemctl", action, config.service_name],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            timeout=config.restart_timeout_seconds,
            check=False,
        )
    finally:
        if needs_start_authorization:
            clear_platform_start_token(config)
    if result.returncode != 0:
        message = result.stdout.strip()[-2000:]
        raise UpgradeError(f"systemctl {action} failed: {message or 'no output'}")


def root_owned_executable(path: Path, label: str) -> Path:
    resolved = path.resolve(strict=True)
    info = resolved.stat()
    if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o022:
        raise UpgradeError(f"{label} must resolve to a root-owned executable not writable by others")
    if not os.access(resolved, os.X_OK):
        raise UpgradeError(f"{label} is not executable")
    return resolved


def database_config(config: Config) -> DatabaseConfig:
    if not config.database_backup_enabled:
        raise UpgradeError(
            "package declares databaseMigration but UPGRADE_DATABASE_BACKUP_ENABLED is false"
        )
    host = os.environ.get("MYSQL_HOST", "")
    database = os.environ.get("MYSQL_DATABASE", "")
    user = os.environ.get("MYSQL_USER", "")
    password = os.environ.get("MYSQL_PASSWORD", "")
    if not re.fullmatch(r"[A-Za-z0-9_.:-]{1,255}", host):
        raise UpgradeError("MYSQL_HOST is missing or invalid for database backup")
    if not re.fullmatch(r"[A-Za-z0-9_]{1,64}", database):
        raise UpgradeError("MYSQL_DATABASE is missing or invalid for database backup")
    if not re.fullmatch(r"[A-Za-z0-9_.@-]{1,128}", user):
        raise UpgradeError("MYSQL_USER is missing or invalid for database backup")
    if not password:
        raise UpgradeError("MYSQL_PASSWORD is required for database backup")
    try:
        port = int(os.environ.get("MYSQL_PORT", "3306"))
    except ValueError as exc:
        raise UpgradeError("MYSQL_PORT is invalid") from exc
    if port < 1 or port > 65535:
        raise UpgradeError("MYSQL_PORT is outside 1..65535")
    return DatabaseConfig(
        host=host,
        port=port,
        database=database,
        user=user,
        password=password,
        mysqldump=root_owned_executable(
            Path(os.environ.get("UPGRADE_MYSQLDUMP_PATH", "/usr/bin/mysqldump")),
            "mysqldump",
        ),
        mysql=root_owned_executable(
            Path(os.environ.get("UPGRADE_MYSQL_PATH", "/usr/bin/mysql")),
            "mysql client",
        ),
    )


def mysql_environment(database: DatabaseConfig) -> dict[str, str]:
    environment = os.environ.copy()
    environment["MYSQL_PWD"] = database.password
    return environment


def mysql_connection_arguments(database: DatabaseConfig) -> list[str]:
    return [
        "--protocol=TCP",
        f"--host={database.host}",
        f"--port={database.port}",
        f"--user={database.user}",
        "--default-character-set=utf8mb4",
    ]


def create_database_backup(
    config: Config,
    database: DatabaseConfig,
    request: dict[str, Any],
) -> dict[str, Any]:
    job_directory = config.database_backup_dir / request["jobId"]
    job_directory.mkdir(parents=True, exist_ok=True, mode=0o700)
    root_owned_private(job_directory, "database backup job directory")
    destination = job_directory / "database.sql"
    temp = job_directory / f".database.{uuid.uuid4().hex}.tmp"
    command = [
        str(database.mysqldump),
        *mysql_connection_arguments(database),
        "--single-transaction",
        "--routines",
        "--triggers",
        "--events",
        "--hex-blob",
        "--set-gtid-purged=OFF",
        "--add-drop-database",
        "--databases",
        database.database,
    ]
    try:
        with temp.open("xb") as output:
            os.chmod(temp, 0o600)
            result = subprocess.run(
                command,
                stdout=output,
                stderr=subprocess.PIPE,
                env=mysql_environment(database),
                timeout=config.database_timeout_seconds,
                check=False,
            )
            output.flush()
            os.fsync(output.fileno())
        if result.returncode != 0:
            error = result.stderr.decode("utf-8", errors="replace")[-2000:].strip()
            raise UpgradeError(f"mysqldump failed: {error or 'no error output'}")
        size = temp.stat().st_size
        if size <= 0:
            raise UpgradeError("mysqldump produced an empty backup")
        digest = sha256_file(temp)
        os.replace(temp, destination)
        fsync_directory(job_directory)
        return {
            "file": str(destination),
            "size": size,
            "sha256": digest,
            "database": database.database,
            "createdAt": utc_now(),
        }
    finally:
        if temp.exists():
            temp.unlink()


def validate_database_backup(
    config: Config,
    metadata: Any,
) -> Path:
    if not isinstance(metadata, dict):
        raise UpgradeError("root job state has no database backup metadata")
    raw_path = metadata.get("file")
    expected_hash = metadata.get("sha256")
    expected_size = metadata.get("size")
    if not isinstance(raw_path, str) or not isinstance(expected_hash, str):
        raise UpgradeError("database backup metadata is incomplete")
    path = Path(raw_path)
    root = config.database_backup_dir.resolve(strict=True)
    resolved = path.resolve(strict=True)
    if root not in resolved.parents:
        raise UpgradeError("database backup path is outside the root-owned backup directory")
    root_owned_private(resolved, "database backup", regular=True)
    if not isinstance(expected_size, int) or expected_size <= 0 or resolved.stat().st_size != expected_size:
        raise UpgradeError("database backup size no longer matches root job state")
    if not re.fullmatch(r"[0-9a-f]{64}", expected_hash) or sha256_file(resolved) != expected_hash:
        raise UpgradeError("database backup SHA-256 verification failed")
    return resolved


def restore_database(
    config: Config,
    database: DatabaseConfig,
    metadata: Any,
) -> None:
    backup = validate_database_backup(config, metadata)
    command = [
        str(database.mysql),
        *mysql_connection_arguments(database),
        "--binary-mode=1",
    ]
    with backup.open("rb") as source:
        result = subprocess.run(
            command,
            stdin=source,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            env=mysql_environment(database),
            timeout=config.database_timeout_seconds,
            check=False,
        )
    if result.returncode != 0:
        error = result.stderr.decode("utf-8", errors="replace")[-2000:].strip()
        raise UpgradeError(f"mysql restore failed: {error or 'no error output'}")


def probe_url(url: str, timeout: int, *, health: bool, expected_version: str | None = None) -> None:
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    request = urllib.request.Request(url, headers={"User-Agent": "sec-alert-updater/1"})
    with opener.open(request, timeout=timeout) as response:
        if response.status < 200 or response.status >= 300:
            raise UpgradeError(f"{url} returned HTTP {response.status}")
        body = response.read(1024 * 1024 + 1)
    if len(body) > 1024 * 1024:
        raise UpgradeError(f"{url} returned an oversized health response")
    if health:
        payload = parse_json(body, f"health response from {url}")
        status_value = payload.get("status")
        if isinstance(payload.get("data"), dict):
            status_value = payload["data"].get("status")
        if payload.get("code") not in (None, 200) or status_value != "UP":
            raise UpgradeError(f"{url} did not report UP")
        if expected_version is not None:
            version_value = payload.get("productVersion")
            if isinstance(payload.get("data"), dict):
                version_value = payload["data"].get("productVersion")
            if version_value != expected_version:
                raise UpgradeError(
                    f"{url} reports version {version_value!r}, expected {expected_version!r}"
                )
    elif not body:
        raise UpgradeError(f"{url} returned an empty response")


def wait_until_healthy(config: Config, expected_version: str | None = None) -> None:
    deadline = time.monotonic() + config.health_timeout_seconds
    last_error = "health check was not attempted"
    while time.monotonic() < deadline:
        try:
            run_systemctl(config, "is-active")
            for url in config.health_urls:
                probe_url(
                    url, config.request_timeout_seconds,
                    health=True, expected_version=expected_version,
                )
            if config.web_url:
                probe_url(config.web_url, config.request_timeout_seconds, health=False)
            return
        except (UpgradeError, OSError, urllib.error.URLError, subprocess.SubprocessError) as exc:
            last_error = str(exc)
            time.sleep(2)
    raise UpgradeError(f"health checks did not pass before timeout: {last_error}")


def load_root_state(config: Config, job_id: str) -> dict[str, Any] | None:
    path = config.state_dir / "jobs" / f"{job_id}.json"
    if not path.exists():
        return None
    root_owned_private(path, "job state", regular=True)
    return parse_json(path.read_bytes(), "job state")


def mirror_final_state(job_fd: int, state: dict[str, Any]) -> None:
    public = {key: value for key, value in state.items() if not key.startswith("_")}
    atomic_write_at(job_fd, "status.json", canonical_json(public), 0o644)


def reconcile_terminal_traffic_gate(
    config: Config,
    request: dict[str, Any],
    state: dict[str, Any],
) -> None:
    if not traffic_block_is_active(config):
        return
    gate = parse_json(config.traffic_block_file.read_bytes(), "upgrade traffic gate")
    if gate.get("jobId") != request.get("jobId"):
        return
    if state.get("status") in {"SUCCEEDED", "ROLLED_BACK"} or state.get("_trafficCanResume") is True:
        clear_application_traffic_block(config, request)


def backup_checkpoint_hash(database_backup: Any) -> str | None:
    if database_backup is None:
        return None
    if not isinstance(database_backup, dict):
        raise UpgradeError("database backup metadata is invalid for a restore checkpoint")
    digest = database_backup.get("sha256")
    if not isinstance(digest, str) or not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise UpgradeError("database backup hash is invalid for a restore checkpoint")
    return digest


def persist_restore_checkpoint(
    reporter: Reporter,
    request: dict[str, Any],
    *,
    field: str,
    kind: str,
    target_release: Path,
    target_activation_job_id: str,
    database_backup: Any,
    phase: str,
    message: str,
) -> None:
    checkpoint = {
        "schemaVersion": SCHEMA_VERSION,
        "kind": kind,
        "jobId": request["jobId"],
        "targetRelease": target_release.name,
        "targetActivationJobId": target_activation_job_id,
        "transitionJobId": request["jobId"],
        "databaseBackupSha256": backup_checkpoint_hash(database_backup),
        "committedAt": utc_now(),
    }
    reporter.update(phase, 96, message, **{field: checkpoint})


def restore_checkpoint_is_committed(
    config: Config,
    reporter: Reporter,
    request: dict[str, Any],
    *,
    field: str,
    kind: str,
    target_release: Path,
    target_activation_job_id: str,
    database_backup: Any,
) -> bool:
    checkpoint = reporter.value.get(field)
    if checkpoint is None:
        return False
    if not isinstance(checkpoint, dict):
        raise UpgradeError(f"{kind} restore checkpoint is corrupt")
    expected = {
        "schemaVersion": SCHEMA_VERSION,
        "kind": kind,
        "jobId": request["jobId"],
        "targetRelease": target_release.name,
        "targetActivationJobId": target_activation_job_id,
        "transitionJobId": request["jobId"],
        "databaseBackupSha256": backup_checkpoint_hash(database_backup),
    }
    if any(checkpoint.get(key) != value for key, value in expected.items()):
        raise UpgradeError(f"{kind} restore checkpoint does not match the requested transaction")
    active = current_release(config)
    assert active is not None
    lineage = active_release_state(config)
    if (active != target_release or lineage.get("release") != target_release.name
            or lineage.get("activationJobId") != target_activation_job_id
            or lineage.get("transitionJobId") != request["jobId"]):
        raise UpgradeError(f"{kind} restore checkpoint disagrees with current release lineage")
    return True


def automatic_rollback(
    config: Config,
    request: dict[str, Any],
    reporter: Reporter,
    failed_release: Path,
    rollback_release: Path,
    reason: Exception | str,
    *,
    rollback_activation_job_id: str,
    database_migration: bool,
    database_backup: Any,
) -> None:
    if database_migration:
        block_application_traffic(config, request, "AUTO_ROLLBACK")
    reporter.update(
        "AUTO_ROLLBACK", 92,
        f"activation failed; stopping service and restoring {rollback_release.name}",
        previousRelease=rollback_release.name,
        currentRelease=failed_release.name,
        databaseMigration=database_migration,
        databaseBackup=database_backup,
    )
    try:
        committed = restore_checkpoint_is_committed(
            config, reporter, request,
            field="_rollbackCommit",
            kind="AUTO_ROLLBACK",
            target_release=rollback_release,
            target_activation_job_id=rollback_activation_job_id,
            database_backup=database_backup if database_migration else None,
        )
        if not committed:
            run_systemctl(config, "stop")
            if database_migration:
                database = database_config(config)
                reporter.update("DATABASE_RESTORE", 94, "restoring the verified pre-upgrade MySQL backup")
                restore_database(config, database, database_backup)
            switch_link(config, config.current_link, rollback_release, request["jobId"])
            write_installed_version(
                config, rollback_release, rollback_activation_job_id, request["jobId"]
            )
            persist_restore_checkpoint(
                reporter, request,
                field="_rollbackCommit",
                kind="AUTO_ROLLBACK",
                target_release=rollback_release,
                target_activation_job_id=rollback_activation_job_id,
                database_backup=database_backup if database_migration else None,
                phase="ROLLBACK_COMMITTED",
                message="database/release rollback committed while service remains stopped",
            )
        else:
            reporter.update(
                "ROLLBACK_RESUME", 97,
                "verified committed rollback checkpoint; skipping repeated database restore",
            )
        reporter.update("ROLLBACK_HEALTH", 98, "starting committed rollback release for health verification")
        run_systemctl(config, "restart")
        wait_until_healthy(config, installed_version(rollback_release))
        mark_active_release_safe(config, request["jobId"])
    except Exception as rollback_error:
        message = f"automatic rollback failed after activation error ({reason}): {rollback_error}"
        reporter.finish(
            "ROLLBACK_FAILED", "ROLLBACK_FAILED", message,
            previousRelease=rollback_release.name,
            currentRelease=failed_release.name,
        )
        append_audit(
            config, "UPGRADE_ROLLBACK_FAILED", request,
            failedRelease=failed_release.name,
            intendedRelease=rollback_release.name,
            activationReason=str(reason)[:2048],
            rollbackReason=str(rollback_error)[:2048],
        )
        return

    append_audit(
        config, "UPGRADE_AUTO_ROLLED_BACK", request,
        failedRelease=failed_release.name,
        currentRelease=rollback_release.name,
        databaseRestored=database_migration,
        reason=str(reason)[:2048],
    )
    message = f"upgrade failed and was automatically rolled back: {reason}"
    reporter.finish(
        "ROLLED_BACK", "ROLLED_BACK", message,
        previousRelease=failed_release.name,
        currentRelease=rollback_release.name,
    )
    if database_migration:
        clear_application_traffic_block(config, request)


def execute_install(config: Config, request: dict[str, Any], reporter: Reporter, workspace: Path) -> None:
    active_release = current_release(config)
    assert active_release is not None
    prior_phase = str(reporter.value.get("phase") or "")
    prior_previous_name = reporter.value.get("previousRelease")
    prior_candidate_name = reporter.value.get("currentRelease")
    active_lineage = active_release_state(config)
    lineage_matches_current = active_lineage.get("release") == active_release.name
    candidate_switch_window = (
        prior_phase in {"PRE_ACTIVATE", "ACTIVATE"}
        and active_release.name == prior_candidate_name
        and active_lineage.get("release") == prior_previous_name
    )
    rollback_switch_window = (
        prior_phase in {
            "AUTO_ROLLBACK", "DATABASE_RESTORE", "ROLLBACK_COMMITTED",
            "ROLLBACK_RESUME", "ROLLBACK_HEALTH",
        }
        and active_release.name == prior_previous_name
        and active_lineage.get("release") == prior_candidate_name
    )
    if not (lineage_matches_current or candidate_switch_window or rollback_switch_window):
        raise UpgradeError("current symlink and root activation lineage disagree outside a recoverable checkpoint")
    actual_version = installed_version(active_release)

    # A killed runner may have been interrupted after it began automatic
    # rollback. Root-owned state is authoritative; finish that rollback before
    # considering any new activation attempt.
    if prior_phase in {
        "AUTO_ROLLBACK", "DATABASE_RESTORE", "ROLLBACK_COMMITTED",
        "ROLLBACK_RESUME", "ROLLBACK_HEALTH",
    }:
        if not isinstance(prior_previous_name, str) or not isinstance(prior_candidate_name, str):
            raise UpgradeError("interrupted rollback state has no release pointers")
        rollback_activation_job_id = reporter.value.get("_previousActivationJobId")
        if not isinstance(rollback_activation_job_id, str) or not SAFE_ID.fullmatch(rollback_activation_job_id):
            raise UpgradeError("interrupted rollback state has no previous activation lineage")
        automatic_rollback(
            config,
            request,
            reporter,
            release_by_name(config, prior_candidate_name),
            release_by_name(config, prior_previous_name),
            "resuming interrupted automatic rollback",
            rollback_activation_job_id=rollback_activation_job_id,
            database_migration=bool(reporter.value.get("databaseMigration")),
            database_backup=reporter.value.get("databaseBackup"),
        )
        return

    resume_previous: Path | None = None
    if actual_version and request["currentVersion"] != actual_version:
        if (
            actual_version == request["targetVersion"]
            and prior_candidate_name == active_release.name
            and isinstance(prior_previous_name, str)
        ):
            resume_previous = release_by_name(config, prior_previous_name)
        else:
            raise UpgradeError(
                f"stale request: installed version is {actual_version}, not {request['currentVersion']}"
            )
    previous_activation_job_id = reporter.value.get("_previousActivationJobId")
    if not isinstance(previous_activation_job_id, str) or not SAFE_ID.fullmatch(previous_activation_job_id):
        if resume_previous is not None:
            raise UpgradeError("interrupted activation has no previous activation lineage")
        previous_activation_job_id = active_lineage["activationJobId"]
    current_semver = semver_tuple(request["currentVersion"])
    target_semver = semver_tuple(request["targetVersion"])
    if current_semver and target_semver and target_semver < current_semver:
        raise UpgradeError("INSTALL requests cannot downgrade; submit an audited ROLLBACK request")
    reporter.update(
        "VERIFY_REQUEST", 8, "request copied into root-owned workspace",
        previousRelease=(resume_previous or active_release).name,
        currentRelease=active_release.name,
        _previousActivationJobId=previous_activation_job_id,
    )
    package = copy_package(config, request, workspace)
    reporter.update("VERIFY_SIGNATURE", 18, "verifying package structure, Ed25519 signature and artifact hashes")
    manifest, backend, web, migration_changes = extract_and_verify_package(
        config, package, workspace, request,
        active_release / "backend" / "security-alert-platform.jar",
    )
    database_migration = bool(manifest.get("databaseMigration", False))
    database: DatabaseConfig | None = database_config(config) if database_migration else None
    reporter.update(
        "PREPARE_RELEASE", 38,
        f"signature and SHA-256 verification succeeded; {len(migration_changes)} migration change(s) detected",
        databaseMigrationChanges=migration_changes[:200],
    )
    new_release = prepare_release(config, manifest, backend, web, workspace)
    rollback_release = resume_previous or active_release
    reporter.update(
        "PRE_ACTIVATE", 62, "immutable release prepared",
        previousRelease=rollback_release.name,
        currentRelease=new_release.name,
        databaseMigration=database_migration,
        _previousActivationJobId=previous_activation_job_id,
    )
    append_audit(
        config, "UPGRADE_VERIFIED", request,
        previousRelease=rollback_release.name, candidateRelease=new_release.name,
        manifestSha256=sha256_file(workspace / "manifest.json"),
    )

    if active_release == new_release:
        database_backup = reporter.value.get("databaseBackup")
        if database_migration:
            block_application_traffic(config, request, "RESUME_ACTIVATION")
            validate_database_backup(config, database_backup)
        try:
            reporter.update("RESUME_ACTIVATION", 80, "resuming health verification of the active candidate")
            write_installed_version(config, new_release, request["jobId"], request["jobId"])
            run_systemctl(config, "restart")
            wait_until_healthy(config, manifest["version"])
            mark_active_release_safe(config, request["jobId"])
            append_audit(config, "UPGRADE_RESUMED_SUCCESS", request, currentRelease=new_release.name)
            reporter.finish(
                "SUCCEEDED", "COMPLETED", "active candidate is healthy; interrupted job completed",
                previousRelease=rollback_release.name, currentRelease=new_release.name,
            )
            if database_migration:
                clear_application_traffic_block(config, request)
        except Exception as resume_error:
            automatic_rollback(
                config, request, reporter, new_release, rollback_release, resume_error,
                rollback_activation_job_id=previous_activation_job_id,
                database_migration=database_migration, database_backup=database_backup,
            )
        return

    database_backup: dict[str, Any] | None = None
    service_stopped_for_backup = False
    if database_migration:
        assert database is not None
        block_application_traffic(config, request, "DATABASE_BACKUP")
        reporter.update("DATABASE_BACKUP", 66, "stopping application before full MySQL backup")
        try:
            run_systemctl(config, "stop")
            service_stopped_for_backup = True
            database_backup = create_database_backup(config, database, request)
            reporter.update(
                "DATABASE_BACKUP_COMPLETE", 70,
                "full MySQL backup completed and SHA-256 was recorded",
                databaseBackup=database_backup,
            )
            append_audit(
                config, "DATABASE_BACKUP_CREATED", request,
                size=database_backup["size"], sha256=database_backup["sha256"],
            )
        except Exception as backup_error:
            recovery_error: Exception | None = None
            if service_stopped_for_backup:
                try:
                    run_systemctl(config, "restart")
                    wait_until_healthy(config, installed_version(active_release))
                except Exception as exc:
                    recovery_error = exc
            if recovery_error:
                raise UpgradeError(
                    f"database backup failed ({backup_error}); old service recovery failed ({recovery_error})"
                ) from recovery_error
            clear_application_traffic_block(config, request)
            raise UpgradeError(f"database backup failed before activation: {backup_error}") from backup_error

    switched = False
    try:
        reporter.update("ACTIVATE", 72, "atomically switching the current release link")
        switch_link(config, config.previous_link, active_release, request["jobId"])
        switch_link(config, config.current_link, new_release, request["jobId"])
        switched = True
        write_installed_version(config, new_release, request["jobId"], request["jobId"])
        reporter.update("RESTART", 80, "restarting application service")
        run_systemctl(config, "restart")
        reporter.update("HEALTH_CHECK", 88, "waiting for backend, proxy and web health checks")
        wait_until_healthy(config, manifest["version"])
        mark_active_release_safe(config, request["jobId"])
        append_audit(
            config, "UPGRADE_SUCCEEDED", request,
            previousRelease=active_release.name, currentRelease=new_release.name,
            databaseBackupSha256=database_backup.get("sha256") if database_backup else None,
        )
        reporter.finish(
            "SUCCEEDED", "COMPLETED", "upgrade activated and all health checks passed",
            previousRelease=active_release.name, currentRelease=new_release.name,
        )
        if database_migration:
            clear_application_traffic_block(config, request)
    except Exception as upgrade_error:
        if not switched:
            if service_stopped_for_backup:
                try:
                    run_systemctl(config, "restart")
                    wait_until_healthy(config, installed_version(active_release))
                    if database_migration:
                        clear_application_traffic_block(config, request)
                except Exception as recovery_error:
                    raise UpgradeError(
                        f"activation failed before switch ({upgrade_error}); old service recovery failed ({recovery_error})"
                    ) from recovery_error
            raise
        automatic_rollback(
            config, request, reporter, new_release, active_release, upgrade_error,
            rollback_activation_job_id=previous_activation_job_id,
            database_migration=database_migration, database_backup=database_backup,
        )


def complete_manual_forward_recovery(
    config: Config,
    request: dict[str, Any],
    reporter: Reporter,
    *,
    original_release: Path,
    original_activation_job_id: str,
    rollback_release: Path,
    database_migration: bool,
    database: DatabaseConfig | None,
    recovery_database_backup: Any,
    rollback_reason: str,
    database_changed: bool,
) -> None:
    recovery_error: Exception | None = None
    try:
        reporter.update(
            "FORWARD_RECOVERY_PREPARE", 93,
            "preparing forward recovery after failed manual rollback",
            _rollbackFailureReason=rollback_reason[:2048],
            _forwardRecoveryDatabaseChanged=database_changed,
        )
        checkpoint_backup = recovery_database_backup if database_migration and database_changed else None
        committed = restore_checkpoint_is_committed(
            config, reporter, request,
            field="_forwardRecoveryCommit",
            kind="MANUAL_FORWARD_RECOVERY",
            target_release=original_release,
            target_activation_job_id=original_activation_job_id,
            database_backup=checkpoint_backup,
        )
        if not committed:
            run_systemctl(config, "stop")
            if database_migration and database_changed:
                if database is None or recovery_database_backup is None:
                    raise UpgradeError("no forward-recovery database backup is available")
                reporter.update(
                    "DATABASE_RECOVERY", 94,
                    "manual rollback failed; restoring the forward MySQL backup",
                    _rollbackFailureReason=rollback_reason[:2048],
                )
                restore_database(config, database, recovery_database_backup)
            switch_link(config, config.current_link, original_release, request["jobId"])
            write_installed_version(
                config, original_release, original_activation_job_id, request["jobId"]
            )
            persist_restore_checkpoint(
                reporter, request,
                field="_forwardRecoveryCommit",
                kind="MANUAL_FORWARD_RECOVERY",
                target_release=original_release,
                target_activation_job_id=original_activation_job_id,
                database_backup=checkpoint_backup,
                phase="DATABASE_RECOVERY_COMMITTED",
                message="forward database/release recovery committed while service remains stopped",
            )
        else:
            reporter.update(
                "DATABASE_RECOVERY_RESUME", 97,
                "verified forward-recovery checkpoint; skipping repeated database restore",
            )
        reporter.update("DATABASE_RECOVERY_HEALTH", 98, "starting recovered release for health verification")
        run_systemctl(config, "restart")
        wait_until_healthy(config, installed_version(original_release))
        mark_active_release_safe(config, request["jobId"])
    except Exception as exc:
        recovery_error = exc

    message = f"requested rollback failed: {rollback_reason}"
    if recovery_error is not None:
        message += f"; forward recovery also failed: {recovery_error}"
    reporter.finish(
        "ROLLBACK_FAILED", "ROLLBACK_FAILED", message,
        previousRelease=rollback_release.name,
        currentRelease=original_release.name,
        _trafficCanResume=bool(database_migration and recovery_error is None),
    )
    append_audit(
        config, "ROLLBACK_FAILED", request,
        targetJobId=request["targetJobId"],
        reason=rollback_reason[:2048],
        recoveryReason=str(recovery_error)[:2048] if recovery_error else None,
    )
    if database_migration and recovery_error is None:
        clear_application_traffic_block(config, request)


def execute_rollback(config: Config, request: dict[str, Any], reporter: Reporter) -> None:
    prior_phase = str(reporter.value.get("phase") or "")
    target_state = load_root_state(config, request["targetJobId"])
    if not target_state or target_state.get("status") not in {"SUCCEEDED", "FAILED", "ROLLBACK_FAILED"}:
        raise UpgradeError("targetJobId does not reference a completed upgrade")
    if target_state.get("type") != "INSTALL":
        raise UpgradeError("targetJobId must reference an INSTALL job; rollback-of-rollback is forbidden")
    rollback_name = target_state.get("previousRelease")
    target_current_name = target_state.get("currentRelease")
    if not isinstance(rollback_name, str) or not SAFE_RELEASE.fullmatch(rollback_name):
        raise UpgradeError("target job has no safe previousRelease")
    if not isinstance(target_current_name, str) or not SAFE_RELEASE.fullmatch(target_current_name):
        raise UpgradeError("target job has no safe currentRelease")
    active_release = current_release(config)
    assert active_release is not None
    rollback_release = release_by_name(config, rollback_name)
    target_current_release = release_by_name(config, target_current_name)
    rollback_activation_job_id = target_state.get("_previousActivationJobId")
    if (not isinstance(rollback_activation_job_id, str)
            or not SAFE_ID.fullmatch(rollback_activation_job_id)):
        raise UpgradeError("target install has no previous activation lineage")
    if installed_version(rollback_release) != request.get("targetVersion"):
        raise UpgradeError("rollback request targetVersion does not match the target release")
    activation = active_release_state(config)
    prior_original = reporter.value.get("previousRelease")
    prior_target = reporter.value.get("currentRelease")
    original_activation_job_id = reporter.value.get("_originalActivationJobId")
    lineage_before_rollback_record = (
        activation.get("release") == target_current_release.name
        and activation.get("activationJobId") == request["targetJobId"]
    )
    lineage_after_rollback_record = (
        activation.get("release") == rollback_release.name
        and activation.get("activationJobId") == rollback_activation_job_id
        and activation.get("transitionJobId") == request["jobId"]
    )
    resuming_switched_rollback = (
        active_release == rollback_release
        and prior_original == target_current_release.name
        and prior_target == rollback_release.name
        and (lineage_before_rollback_record or lineage_after_rollback_record)
        and isinstance(original_activation_job_id, str)
        and SAFE_ID.fullmatch(original_activation_job_id)
    )
    if active_release == target_current_release:
        if not lineage_before_rollback_record:
            raise UpgradeError(
                "stale rollback: targetJobId is not the activation that produced the current release"
            )
        if installed_version(active_release) != request["currentVersion"]:
            raise UpgradeError("stale rollback: installed version differs from request fromVersion")
    elif not resuming_switched_rollback:
        raise UpgradeError(
            f"stale rollback: current release {active_release.name} was not activated by targetJobId"
        )

    if resuming_switched_rollback:
        original_release = target_current_release
    else:
        original_release = active_release
        original_activation_job_id = activation["activationJobId"]
    database_migration = bool(target_state.get("databaseMigration"))
    database = database_config(config) if database_migration else None
    target_database_backup = target_state.get("databaseBackup")
    if database_migration:
        validate_database_backup(config, target_database_backup)
        block_application_traffic(config, request, "MANUAL_ROLLBACK")

    recovery_database_backup = reporter.value.get("recoveryDatabaseBackup")
    forward_recovery_pending = (
        reporter.value.get("_forwardRecoveryCommit") is not None
        or prior_phase in {
            "DATABASE_RECOVERY", "DATABASE_RECOVERY_COMMITTED",
            "DATABASE_RECOVERY_RESUME", "DATABASE_RECOVERY_HEALTH", "FORWARD_RECOVERY_PREPARE",
        }
    )
    if forward_recovery_pending:
        rollback_reason = reporter.value.get("_rollbackFailureReason")
        if not isinstance(rollback_reason, str) or not rollback_reason:
            raise UpgradeError("interrupted forward recovery has no rollback failure reason")
        database_changed = reporter.value.get("_forwardRecoveryDatabaseChanged")
        if not isinstance(database_changed, bool):
            raise UpgradeError("interrupted forward recovery has no database-change checkpoint")
        complete_manual_forward_recovery(
            config, request, reporter,
            original_release=original_release,
            original_activation_job_id=original_activation_job_id,
            rollback_release=rollback_release,
            database_migration=database_migration,
            database=database,
            recovery_database_backup=recovery_database_backup,
            rollback_reason=rollback_reason,
            database_changed=database_changed,
        )
        return

    reporter.update(
        "PRE_ACTIVATE", 55, f"validated rollback target {rollback_release.name}",
        previousRelease=original_release.name,
        currentRelease=rollback_release.name,
        databaseMigration=database_migration,
        databaseBackup=target_database_backup,
        _originalActivationJobId=original_activation_job_id,
        _rollbackActivationJobId=rollback_activation_job_id,
    )
    rollback_committed = restore_checkpoint_is_committed(
        config, reporter, request,
        field="_rollbackCommit",
        kind="MANUAL_ROLLBACK",
        target_release=rollback_release,
        target_activation_job_id=rollback_activation_job_id,
        database_backup=target_database_backup if database_migration else None,
    )
    database_restore_started = rollback_committed
    try:
        if not rollback_committed:
            if database_migration:
                assert database is not None
                run_systemctl(config, "stop")
                if recovery_database_backup is None:
                    if active_release == rollback_release:
                        raise UpgradeError("interrupted database rollback has no forward-recovery backup")
                    reporter.update("DATABASE_BACKUP", 62, "backing up current MySQL state before manual rollback")
                    recovery_database_backup = create_database_backup(config, database, request)
                    reporter.update(
                        "DATABASE_BACKUP_COMPLETE", 68,
                        "forward-recovery MySQL backup completed",
                        recoveryDatabaseBackup=recovery_database_backup,
                    )
                else:
                    validate_database_backup(config, recovery_database_backup)
                reporter.update("DATABASE_RESTORE", 72, "restoring target job's pre-upgrade MySQL backup")
                database_restore_started = True
                restore_database(config, database, target_database_backup)

            switch_link(config, config.previous_link, original_release, request["jobId"])
            switch_link(config, config.current_link, rollback_release, request["jobId"])
            write_installed_version(
                config, rollback_release, rollback_activation_job_id, request["jobId"]
            )
            persist_restore_checkpoint(
                reporter, request,
                field="_rollbackCommit",
                kind="MANUAL_ROLLBACK",
                target_release=rollback_release,
                target_activation_job_id=rollback_activation_job_id,
                database_backup=target_database_backup if database_migration else None,
                phase="ROLLBACK_COMMITTED",
                message="manual database/release rollback committed while service remains stopped",
            )
        else:
            reporter.update(
                "ROLLBACK_RESUME", 74,
                "verified committed manual rollback; skipping repeated database restore",
            )
        reporter.update("RESTART", 75, "restarting application service after rollback switch")
        run_systemctl(config, "restart")
        reporter.update("HEALTH_CHECK", 88, "checking rolled-back release health")
        wait_until_healthy(config, installed_version(rollback_release))
        mark_active_release_safe(config, request["jobId"])
        append_audit(
            config, "ROLLBACK_SUCCEEDED", request,
            previousRelease=original_release.name,
            currentRelease=rollback_release.name,
            targetJobId=request["targetJobId"],
            databaseRestored=database_migration,
        )
        reporter.finish(
            "SUCCEEDED", "COMPLETED", "requested rollback completed",
            previousRelease=original_release.name, currentRelease=rollback_release.name,
        )
        if database_migration:
            clear_application_traffic_block(config, request)
    except Exception as rollback_error:
        complete_manual_forward_recovery(
            config, request, reporter,
            original_release=original_release,
            original_activation_job_id=original_activation_job_id,
            rollback_release=rollback_release,
            database_migration=database_migration,
            database=database,
            recovery_database_backup=recovery_database_backup,
            rollback_reason=str(rollback_error),
            database_changed=bool(database_restore_started or rollback_committed),
        )


def open_directory_nofollow(path: Path) -> int:
    if not path.is_absolute():
        raise UpgradeError("security-sensitive directory paths must be absolute")
    current_fd = os.open("/", os.O_RDONLY | os.O_DIRECTORY)
    try:
        for part in path.parts[1:]:
            next_fd = os.open(
                part,
                os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW,
                dir_fd=current_fd,
            )
            os.close(current_fd)
            current_fd = next_fd
        return current_fd
    except Exception:
        os.close(current_fd)
        raise


def open_job_directory(queue_fd: int, job_id: str) -> int:
    return os.open(
        job_id,
        os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW,
        dir_fd=queue_fd,
    )


def marker_exists(job_fd: int, name: str) -> bool:
    try:
        info = os.stat(name, dir_fd=job_fd, follow_symlinks=False)
    except FileNotFoundError:
        return False
    if stat.S_ISDIR(info.st_mode):
        raise UpgradeError(f"queue marker {name} must not be a directory")
    return True


def queue_has_pending_markers(config: Config) -> bool:
    queue_fd = open_directory_nofollow(config.queue_dir)
    try:
        for job_name in os.listdir(queue_fd):
            try:
                job_fd = open_job_directory(queue_fd, job_name)
            except (FileNotFoundError, NotADirectoryError, OSError):
                continue
            try:
                if marker_exists(job_fd, ".ready") or marker_exists(job_fd, ".processing"):
                    return True
            finally:
                os.close(job_fd)
        return False
    finally:
        os.close(queue_fd)


def root_has_incomplete_jobs(config: Config) -> bool:
    jobs = config.state_dir / "jobs"
    root_owned_private(jobs, "root job-state directory")
    cleaned_temporary = False
    incomplete = False
    for path in jobs.iterdir():
        info = path.lstat()
        if re.fullmatch(r"\.[A-Za-z0-9._-]+\.json\.[0-9a-f]{32}\.tmp", path.name):
            if (not stat.S_ISREG(info.st_mode) or info.st_uid != 0
                    or stat.S_IMODE(info.st_mode) != 0o600):
                raise UpgradeError(f"unsafe root job-state temporary file: {path.name}")
            path.unlink()
            cleaned_temporary = True
            continue
        if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o022:
            raise UpgradeError(f"unsafe root job-state entry: {path.name}")
        if path.suffix != ".json":
            raise UpgradeError(f"unexpected root job-state entry: {path.name}")
        value = parse_json(path.read_bytes(), f"root job state {path.name}")
        if value.get("status") not in FINAL_STATUSES:
            incomplete = True
    if cleaned_temporary:
        fsync_directory(jobs)
    return incomplete


def traffic_block_is_active(config: Config) -> bool:
    path = config.traffic_block_file
    try:
        root_owned_private(path, "upgrade traffic gate", regular=True)
    except FileNotFoundError:
        return False
    parse_json(path.read_bytes(), "upgrade traffic gate")
    return True


def platform_state_is_safe(config: Config) -> bool:
    active = current_release(config)
    assert active is not None
    lineage = active_release_state(config)
    return lineage.get("release") == active.name and lineage.get("safeToStart") is True


def guard_denied(message: str) -> int:
    print(message, file=sys.stderr)
    return 77


def platform_start_guard(config: Config) -> int:
    if os.geteuid() != 0:
        raise UpgradeError("platform start guard must execute as root")
    try:
        token_info = config.start_token.lstat()
    except FileNotFoundError:
        token_info = None
    if token_info is not None:
        if (not stat.S_ISREG(token_info.st_mode) or token_info.st_uid != 0
                or token_info.st_mode & 0o077):
            raise UpgradeError("platform start token is unsafe")
        clear_platform_start_token(config)
        return 0
    if traffic_block_is_active(config):
        return guard_denied("persistent database-recovery traffic gate blocks platform start")
    if root_has_incomplete_jobs(config):
        return guard_denied("root-owned incomplete upgrade transaction blocks platform start")
    if queue_has_pending_markers(config):
        return guard_denied(
            "pending upgrade recovery marker blocks platform start; wait for security-alert-updater.service"
        )
    if not platform_state_is_safe(config):
        return guard_denied("current release and root activation safety state do not agree")
    return 0


def process_job(config: Config, queue_fd: int, job_id: str) -> bool:
    if not SAFE_ID.fullmatch(job_id):
        return False
    job_fd = open_job_directory(queue_fd, job_id)
    workspace: Path | None = None
    reporter: Reporter | None = None
    request: dict[str, Any] = {"jobId": job_id, "type": "UNKNOWN"}
    claimed = False
    try:
        if marker_exists(job_fd, ".ready"):
            if marker_exists(job_fd, ".processing"):
                safe_unlink_at(job_fd, ".ready")
            else:
                os.rename(".ready", ".processing", src_dir_fd=job_fd, dst_dir_fd=job_fd)
            claimed = True
        elif marker_exists(job_fd, ".processing"):
            claimed = True
        if not claimed:
            return False

        request_raw = read_file_at(job_fd, "request.json", 64 * 1024)
        request_hash = sha256_bytes(request_raw)
        request = parse_json(request_raw, "request.json")
        request_type = validate_request(request, job_id)
        prior = load_root_state(config, job_id)
        if prior and prior.get("status") in FINAL_STATUSES:
            if prior.get("_requestHash") != request_hash:
                raise UpgradeError("jobId was reused with different request content")
            try:
                reconcile_terminal_traffic_gate(config, request, prior)
            except Exception as gate_error:
                print(
                    f"terminal job {job_id} left traffic gated: {gate_error}",
                    file=sys.stderr,
                    flush=True,
                )
            mirror_final_state(job_fd, prior)
            return True
        if prior and prior.get("_requestHash") not in (None, request_hash):
            raise UpgradeError("in-progress jobId was reused with different request content")

        workspace = Path(tempfile.mkdtemp(prefix=f"{job_id}-", dir=config.work_dir))
        atomic_write(workspace / "request.json", request_raw, 0o600)
        reporter = Reporter(config, job_fd, job_id, request, request_hash, prior)
        append_audit(config, "UPGRADE_REQUEST_CLAIMED", request, requestType=request_type)
        if request_type == "INSTALL":
            execute_install(config, request, reporter, workspace)
        else:
            execute_rollback(config, request, reporter)
        return True
    except Exception as exc:
        message = str(exc)[:2048] or exc.__class__.__name__
        if reporter is None:
            try:
                request_hash = sha256_bytes(canonical_json(request))
                request.setdefault("schemaVersion", SCHEMA_VERSION)
                request.setdefault("jobId", job_id)
                request.setdefault("type", "UNKNOWN")
                request.setdefault("submittedBy", "unknown")
                request.setdefault("submittedAt", utc_now())
                request.setdefault("currentVersion", "unknown")
                reporter = Reporter(config, job_fd, job_id, request, request_hash)
            except Exception:
                reporter = None
        if reporter is not None and reporter.value.get("status") not in FINAL_STATUSES:
            reporter.finish("FAILED", "FAILED", message)
        try:
            append_audit(config, "UPGRADE_FAILED", request, reason=message)
        except Exception as audit_error:
            print(f"unable to append failure audit record: {audit_error}", file=sys.stderr, flush=True)
        return True
    finally:
        try:
            safe_unlink_at(job_fd, ".processing")
            safe_unlink_at(job_fd, ".ready")
        except Exception as exc:
            print(f"unable to clear marker for {job_id}: {exc}", file=sys.stderr, flush=True)
        os.close(job_fd)
        if workspace is not None and workspace.exists():
            try:
                if workspace.parent.resolve() != config.work_dir.resolve():
                    raise UpgradeError("refusing to remove workspace outside configured work directory")
                shutil.rmtree(workspace)
            except Exception as exc:
                print(f"unable to clean workspace for {job_id}: {exc}", file=sys.stderr, flush=True)


def write_heartbeat(config: Config) -> None:
    """Root-owned liveness signal consumed by the application preflight.

    Written by the systemd heartbeat timer and on every queue scan. The web
    application must treat a missing or stale heartbeat as "runner not ready"
    instead of trusting the static dispatcher-enabled flag.
    """
    atomic_write(config.heartbeat_file, canonical_json({
        "schemaVersion": SCHEMA_VERSION,
        "runner": "sec-alert-updater",
        "pid": os.getpid(),
        "at": utc_now(),
    }), 0o644)


def validate_runtime(config: Config) -> None:
    if os.geteuid() != 0:
        raise UpgradeError("the upgrade runner must execute as root")
    for directory, mode in (
        (config.state_dir, 0o700),
        (config.state_dir / "jobs", 0o700),
        (config.work_dir, 0o700),
        (config.database_backup_dir, 0o700),
        (config.releases_dir, 0o755),
        (config.audit_log.parent, 0o750),
        (config.lock_file.parent, 0o755),
        (config.start_token.parent, 0o700),
        (config.traffic_block_file.parent, 0o755),
    ):
        directory.mkdir(parents=True, exist_ok=True, mode=mode)
    for directory, label in (
        (config.state_dir, "upgrade state directory"),
        (config.work_dir, "upgrade work directory"),
        (config.database_backup_dir, "database backup directory"),
        (config.releases_dir, "release directory"),
        (config.audit_log.parent, "upgrade audit directory"),
        (config.lock_file.parent, "upgrade runtime directory"),
        (config.start_token.parent, "platform start-token directory"),
        (config.traffic_block_file.parent, "upgrade traffic-gate directory"),
    ):
        root_owned_private(directory, label)
    if not config.queue_dir.is_dir() or config.queue_dir.is_symlink():
        raise UpgradeError("upgrade queue directory is missing or unsafe")
    if not config.package_dir.is_dir() or config.package_dir.is_symlink():
        raise UpgradeError("upgrade package directory is missing or unsafe")
    verify_public_key(config)
    current_release(config)


def reject_unsafe_queue_entry(queue_fd: int, name: str) -> None:
    """Remove trigger markers from an invalid/symlink job so the path unit cannot spin."""
    try:
        info = os.stat(name, dir_fd=queue_fd, follow_symlinks=False)
    except FileNotFoundError:
        return
    if stat.S_ISLNK(info.st_mode):
        os.unlink(name, dir_fd=queue_fd)
        os.fsync(queue_fd)
        print(f"removed unsafe symlink queue entry: {name!r}", file=sys.stderr, flush=True)
        return
    if not stat.S_ISDIR(info.st_mode):
        return
    try:
        job_fd = open_job_directory(queue_fd, name)
    except OSError:
        return
    try:
        try:
            atomic_write_at(job_fd, "status.json", canonical_json({
                "schemaVersion": SCHEMA_VERSION,
                "jobId": name,
                "phase": "FAILED",
                "progress": 100,
                "status": "FAILED",
                "message": "job directory name is invalid",
                "logs": [],
                "startedAt": utc_now(),
                "finishedAt": utc_now(),
                "previousRelease": None,
                "currentRelease": None,
            }), 0o644)
        except (OSError, UnicodeError) as exc:
            print(f"unable to write rejection status for {name!r}: {exc}", file=sys.stderr, flush=True)
        finally:
            safe_unlink_at(job_fd, ".ready")
            safe_unlink_at(job_fd, ".processing")
    finally:
        os.close(job_fd)


def recover_platform_after_scan(config: Config) -> None:
    """Recover a boot-blocked safe release after all durable work is terminal."""
    if traffic_block_is_active(config):
        print("platform remains stopped: persistent traffic gate is active", file=sys.stderr, flush=True)
        return
    if root_has_incomplete_jobs(config):
        print("platform remains stopped: root upgrade transaction is incomplete", file=sys.stderr, flush=True)
        return
    if queue_has_pending_markers(config):
        print("platform remains stopped: queue still has pending markers", file=sys.stderr, flush=True)
        return
    if not platform_state_is_safe(config):
        print("platform remains stopped: active release has no healthy root verdict", file=sys.stderr, flush=True)
        return
    try:
        run_systemctl(config, "is-active")
        return
    except UpgradeError:
        pass
    active = current_release(config)
    assert active is not None
    print(f"starting verified safe release after queue recovery: {active.name}", flush=True)
    run_systemctl(config, "start")
    wait_until_healthy(config, installed_version(active))


def scan(config: Config) -> int:
    lock_fd = os.open(
        config.lock_file,
        os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW,
        0o600,
    )
    lock_info = os.fstat(lock_fd)
    if not stat.S_ISREG(lock_info.st_mode) or lock_info.st_uid != 0 or lock_info.st_mode & 0o077:
        os.close(lock_fd)
        raise UpgradeError("upgrade lock file must be a root-only regular file")
    with os.fdopen(lock_fd, "r+") as lock:
        try:
            fcntl.flock(lock.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            print("another upgrade runner holds the global flock", file=sys.stderr)
            return 75
        write_heartbeat(config)
        processed = 0
        queue_fd = open_directory_nofollow(config.queue_dir)
        try:
            for job_id in sorted(os.listdir(queue_fd)):
                if not SAFE_ID.fullmatch(job_id):
                    reject_unsafe_queue_entry(queue_fd, job_id)
                    continue
                try:
                    if process_job(config, queue_fd, job_id):
                        processed += 1
                except (NotADirectoryError, FileNotFoundError, OSError) as exc:
                    print(f"unable to process queue entry {job_id}: {exc}", file=sys.stderr, flush=True)
                    reject_unsafe_queue_entry(queue_fd, job_id)
        finally:
            os.close(queue_fd)
        recover_platform_after_scan(config)
        print(f"upgrade scan complete; processed={processed}", flush=True)
    return 0


def main() -> int:
    try:
        config = Config.from_environment()
        if sys.argv[1:] == ["--platform-start-guard"]:
            return platform_start_guard(config)
        if sys.argv[1:] == ["--heartbeat"]:
            # Full validation is deliberate: a broken runner must stop
            # heartbeating so the application preflight turns fail-closed.
            validate_runtime(config)
            write_heartbeat(config)
            return 0
        if sys.argv[1:]:
            raise UpgradeError("unsupported command-line arguments")
        validate_runtime(config)
        return scan(config)
    except UpgradeError as exc:
        print(f"upgrade runner refused to start: {exc}", file=sys.stderr)
        return 1
    except Exception as exc:
        print(f"unexpected upgrade runner failure: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
