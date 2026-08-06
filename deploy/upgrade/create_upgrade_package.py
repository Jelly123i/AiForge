#!/usr/bin/env python3
"""Create a signed, full-release offline upgrade package.

Only the manifest is signed directly.  Its SHA-256 fields bind the backend and
web artifacts to that signature.  The private key must stay on the build/signing
host and must never be copied to a production platform.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import platform
import re
import stat
import subprocess
import sys
import tarfile
import tempfile
import uuid
import zipfile
from pathlib import Path, PurePosixPath


SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{2,127}$")
SAFE_VERSION = re.compile(r"^V?\d+\.\d+\.\d+(?:\+[A-Za-z0-9._-]+)?$")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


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
                    raise ValueError(f"backend JAR has duplicate migration entry: {entry.filename}")
                if entry.file_size < 0 or entry.file_size > 16 * 1024**2:
                    raise ValueError(f"backend migration is too large: {entry.filename}")
                total += entry.file_size
                if len(result) >= 1000 or total > 64 * 1024**2:
                    raise ValueError("backend JAR contains too many or oversized migrations")
                digest = hashlib.sha256()
                read = 0
                with archive.open(entry, "r") as source:
                    for chunk in iter(lambda: source.read(1024 * 1024), b""):
                        read += len(chunk)
                        if read > entry.file_size:
                            raise ValueError(f"migration exceeded declared size: {entry.filename}")
                        digest.update(chunk)
                if read != entry.file_size:
                    raise ValueError(f"migration is truncated: {entry.filename}")
                result[entry.filename] = digest.hexdigest()
            return dict(sorted(result.items()))
    except (OSError, zipfile.BadZipFile) as exc:
        raise ValueError("backend is not a readable Spring Boot JAR") from exc


def jar_database_migrations(path: Path) -> list[str]:
    return list(jar_database_migration_hashes(path))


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


def normalize_arch(value: str) -> str:
    return {"amd64": "x86_64", "x64": "x86_64", "arm64": "aarch64"}.get(
        value.lower(), value.lower()
    )


def parse_changes(values: list[str]) -> list[dict[str, str]]:
    if not values or len(values) > 500:
        raise ValueError("provide between 1 and 500 --change entries")
    changes: list[dict[str, str]] = []
    seen: set[tuple[str, str, str]] = set()
    for value in values:
        parts = value.split(":", 2)
        if len(parts) != 3:
            raise ValueError("change must use ACTION:POSIX_PATH:SUMMARY")
        action, raw_path, summary = parts
        action = action.strip().upper()
        path = raw_path.strip()
        summary = summary.strip()
        if action not in {"ADD", "MODIFY", "DELETE"}:
            raise ValueError(f"unsupported change action: {action}")
        path_parts = path.split("/")
        if (not path or len(path) > 1024 or "\\" in path or "\x00" in path
                or path.startswith("/") or any(item in {"", ".", ".."} for item in path_parts)):
            raise ValueError(f"change path must be a safe POSIX relative path: {path!r}")
        if not summary or len(summary) > 500 or "\x00" in summary:
            raise ValueError("change summary must contain 1..500 characters")
        key = (action, path, summary)
        if key in seen:
            raise ValueError(f"duplicate change entry: {action}:{path}")
        seen.add(key)
        changes.append({"action": action, "path": path, "summary": summary})
    return changes


def validate_private_key(path: Path) -> None:
    if path.is_symlink() or not path.is_file():
        raise ValueError("private key must be a regular, non-symlink file")
    mode = path.stat().st_mode
    if mode & (stat.S_IRWXG | stat.S_IRWXO):
        raise ValueError("private key must not be accessible by group or other users (use chmod 600)")
    result = subprocess.run(
        ["openssl", "pkey", "-in", str(path), "-text", "-noout"],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        check=False,
        timeout=15,
    )
    if result.returncode != 0 or "ED25519" not in result.stdout.upper():
        raise ValueError("private key is not a valid Ed25519 key")


def add_web_tree(web_dir: Path, archive_path: Path) -> None:
    if not (web_dir / "index.html").is_file():
        raise ValueError("web directory must contain index.html")
    files: list[Path] = []
    directories: set[Path] = set()
    for path in web_dir.rglob("*"):
        relative = path.relative_to(web_dir)
        if path.is_symlink():
            raise ValueError(f"web tree must not contain symbolic links: {relative}")
        if path.is_dir():
            directories.add(relative)
        elif path.is_file():
            files.append(relative)
        else:
            raise ValueError(f"web tree contains a special file: {relative}")

    with tarfile.open(archive_path, "w:gz", format=tarfile.PAX_FORMAT) as archive:
        for relative in sorted(directories, key=lambda item: item.as_posix()):
            name = PurePosixPath(*relative.parts).as_posix()
            info = tarfile.TarInfo(name=name)
            info.type = tarfile.DIRTYPE
            info.mode = 0o755
            info.uid = info.gid = 0
            info.uname = info.gname = "root"
            info.mtime = 0
            archive.addfile(info)
        for relative in sorted(files, key=lambda item: item.as_posix()):
            source = web_dir / relative
            name = PurePosixPath(*relative.parts).as_posix()
            info = tarfile.TarInfo(name=name)
            info.size = source.stat().st_size
            info.mode = 0o644
            info.uid = info.gid = 0
            info.uname = info.gname = "root"
            info.mtime = 0
            with source.open("rb") as stream:
                archive.addfile(info, stream)


def sign_manifest(private_key: Path, manifest_path: Path) -> bytes:
    result = subprocess.run(
        [
            "openssl", "pkeyutl", "-sign", "-inkey", str(private_key),
            "-rawin", "-in", str(manifest_path),
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
        timeout=30,
    )
    if result.returncode != 0:
        raise ValueError(f"unable to sign manifest: {result.stderr.decode(errors='replace').strip()}")
    if len(result.stdout) != 64:
        raise ValueError("OpenSSL did not produce a 64-byte Ed25519 signature")
    return result.stdout


def verify_signature(private_key: Path, manifest_path: Path, signature: bytes, work: Path) -> None:
    public_key = work / "public.pem"
    signature_path = work / "manifest.sig.bin"
    signature_path.write_bytes(signature)
    export = subprocess.run(
        ["openssl", "pkey", "-in", str(private_key), "-pubout", "-out", str(public_key)],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
        timeout=15,
    )
    if export.returncode != 0:
        raise ValueError("unable to derive the Ed25519 public key")
    verify = subprocess.run(
        [
            "openssl", "pkeyutl", "-verify", "-pubin", "-inkey", str(public_key),
            "-rawin", "-in", str(manifest_path), "-sigfile", str(signature_path),
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
        timeout=15,
    )
    if verify.returncode != 0:
        raise ValueError("post-signature verification failed")


def arguments() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Create a signed platform upgrade ZIP")
    parser.add_argument("--backend", required=True, type=Path, help="built security-alert-platform.jar")
    parser.add_argument(
        "--current-backend", type=Path,
        help="current production JAR used to prove added/modified/deleted Flyway migrations; "
             "without it databaseMigration is conservatively true",
    )
    parser.add_argument("--web-dir", required=True, type=Path, help="built Vue dist directory")
    parser.add_argument("--private-key", required=True, type=Path, help="offline Ed25519 private key")
    parser.add_argument("--version", required=True, help="target product version, for example V1.1.0")
    parser.add_argument(
        "--compatible-from", action="append", required=True,
        help="allowed source version; repeat for multiple versions (use '*' deliberately)",
    )
    parser.add_argument("--release-notes", default="", help="short release notes")
    parser.add_argument(
        "--change", action="append", required=True, metavar="ACTION:POSIX_PATH:SUMMARY",
        help="signed ADD/MODIFY/DELETE change entry; repeat for every release change",
    )
    parser.add_argument(
        "--database-migration", action="store_true",
        help="declare that activation may migrate MySQL and therefore requires full backup/restore support",
    )
    parser.add_argument("--package-id", default=None, help="stable package ID; defaults to UUID")
    parser.add_argument("--target-os", default="linux")
    parser.add_argument("--target-arch", default=normalize_arch(platform.machine()))
    parser.add_argument("--min-free-space-bytes", type=int, default=1024**3)
    parser.add_argument("--output", required=True, type=Path)
    return parser.parse_args()


def main() -> int:
    args = arguments()
    try:
        if args.backend.is_symlink() or not args.backend.is_file():
            raise ValueError("backend must be a regular, non-symlink file")
        if args.web_dir.is_symlink() or not args.web_dir.is_dir():
            raise ValueError("web-dir must be a regular, non-symlink directory")
        if args.current_backend is not None and (
            args.current_backend.is_symlink() or not args.current_backend.is_file()
        ):
            raise ValueError("current-backend must be a regular, non-symlink file")
        validate_private_key(args.private_key)
        backend = args.backend.resolve(strict=True)
        web_dir = args.web_dir.resolve(strict=True)
        current_backend = args.current_backend.resolve(strict=True) if args.current_backend else None
        private_key = args.private_key.resolve(strict=True)
        if not SAFE_VERSION.fullmatch(args.version):
            raise ValueError("version contains unsupported characters")
        package_id = args.package_id or str(uuid.uuid4())
        if not SAFE_ID.fullmatch(package_id):
            raise ValueError("package-id contains unsupported characters")
        if any(item != "*" and not SAFE_VERSION.fullmatch(item) for item in args.compatible_from):
            raise ValueError("compatible-from contains an invalid version")
        if len(args.compatible_from) > 100:
            raise ValueError("compatible-from must not contain more than 100 versions")
        if len(args.release_notes) > 8_000:
            raise ValueError("release-notes must not exceed 8000 characters")
        target_os = args.target_os.lower()
        target_arch = normalize_arch(args.target_arch)
        if target_os not in {"linux", "any"}:
            raise ValueError("target-os must be linux or any")
        if target_arch not in {"x86_64", "aarch64", "any"}:
            raise ValueError("target-arch must be x86_64, aarch64, or any")
        if args.min_free_space_bytes < 0 or args.min_free_space_bytes > 10 * 1024**4:
            raise ValueError("min-free-space-bytes must not be negative")
        changes = parse_changes(args.change)
        output = args.output.absolute()
        output.parent.mkdir(parents=True, exist_ok=True)
        if output.exists():
            raise ValueError(f"refusing to overwrite existing output: {output}")
        with tempfile.TemporaryDirectory(prefix="sec-alert-package-") as directory:
            work = Path(directory)
            web_archive = work / "web.tar.gz"
            add_web_tree(web_dir, web_archive)
            migrations = jar_database_migration_hashes(backend)
            if current_backend is None:
                migration_baseline = None
                migration_changes = [{"action": "BASELINE_UNAVAILABLE"}]
                database_migration = True
            else:
                baseline_migrations = jar_database_migration_hashes(current_backend)
                migration_baseline = {
                    "backendSha256": sha256_file(current_backend),
                    "entries": baseline_migrations,
                }
                migration_changes = database_migration_changes(baseline_migrations, migrations)
                database_migration = bool(args.database_migration or migration_changes)
            manifest = {
                "schemaVersion": 1,
                "packageId": package_id,
                "version": args.version,
                "compatibleFrom": args.compatible_from,
                "backendSha256": sha256_file(backend),
                "webSha256": sha256_file(web_archive),
                "releaseNotes": args.release_notes,
                "databaseMigration": database_migration,
                "migrationBaseline": migration_baseline,
                "migrationChanges": migration_changes,
                "changes": changes,
                "targetOs": target_os,
                "targetArch": target_arch,
                "minFreeSpaceBytes": args.min_free_space_bytes,
            }
            manifest_path = work / "manifest.json"
            manifest_path.write_bytes(
                (json.dumps(manifest, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n").encode("utf-8")
            )
            signature = sign_manifest(private_key, manifest_path)
            verify_signature(private_key, manifest_path, signature, work)
            encoded_signature = base64.b64encode(signature) + b"\n"

            with zipfile.ZipFile(output, "x", compression=zipfile.ZIP_STORED, allowZip64=True) as package:
                package.writestr("manifest.json", manifest_path.read_bytes())
                package.writestr("manifest.sig", encoded_signature)
                package.write(backend, "backend/security-alert-platform.jar")
                package.write(web_archive, "web.tar.gz")
        print(json.dumps({
            "packageId": package_id,
            "version": args.version,
            "output": str(output),
            "sha256": sha256_file(output),
            "size": output.stat().st_size,
            "databaseMigration": database_migration,
            "detectedMigrations": list(migrations),
            "migrationChanges": migration_changes,
            "migrationBaselineBackend": str(current_backend) if current_backend else None,
        }, ensure_ascii=False, indent=2))
        return 0
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        print(f"package creation failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
