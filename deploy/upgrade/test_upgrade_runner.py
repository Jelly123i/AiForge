import hashlib
import io
import json
import sys
import tempfile
import types
import unittest
import zipfile
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
try:
    import fcntl  # noqa: F401
except ImportError:
    sys.modules["fcntl"] = types.ModuleType("fcntl")
import create_upgrade_package
import upgrade_runner


class DatabaseMigrationChangesTest(unittest.TestCase):
    def test_package_builder_and_runner_agree_on_versioned_and_repeatable_migration_changes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            baseline = root / "baseline.jar"
            candidate = root / "candidate.jar"
            write_jar(baseline, {
                "V1__baseline.sql": b"create table baseline (id bigint);",
                "V2__modified.sql": b"create table changed (id bigint);",
                "V3__deleted.sql": b"create table deleted (id bigint);",
                "R__refresh_views.sql": b"create view v as select 1;",
                "R__deleted_report.sql": b"create view old_report as select 1;",
            })
            write_jar(candidate, {
                "V1__baseline.sql": b"create table baseline (id bigint);",
                "V2__modified.sql": b"create table changed (id bigint, name varchar(32));",
                "V4__added.sql": b"create table added (id bigint);",
                "R__refresh_views.sql": b"create view v as select 2;",
                "R__added_report.sql": b"create view report as select 1;",
            })

            package_baseline = create_upgrade_package.jar_database_migration_hashes(baseline)
            package_candidate = create_upgrade_package.jar_database_migration_hashes(candidate)
            runner_baseline = upgrade_runner.jar_database_migration_hashes(baseline)
            runner_candidate = upgrade_runner.jar_database_migration_hashes(candidate)
            package_changes = create_upgrade_package.database_migration_changes(
                package_baseline, package_candidate
            )
            runner_changes = upgrade_runner.database_migration_changes(
                runner_baseline, runner_candidate
            )

        self.assertEqual([
            {"action": "ADD", "path": migration_path("R__added_report.sql"),
             "newSha256": sha256(b"create view report as select 1;")},
            {"action": "DELETE", "path": migration_path("R__deleted_report.sql"),
             "oldSha256": sha256(b"create view old_report as select 1;")},
            {"action": "MODIFY", "path": migration_path("R__refresh_views.sql"),
             "oldSha256": sha256(b"create view v as select 1;"),
             "newSha256": sha256(b"create view v as select 2;")},
            {"action": "MODIFY", "path": migration_path("V2__modified.sql"),
             "oldSha256": sha256(b"create table changed (id bigint);"),
             "newSha256": sha256(b"create table changed (id bigint, name varchar(32));")},
            {"action": "DELETE", "path": migration_path("V3__deleted.sql"),
             "oldSha256": sha256(b"create table deleted (id bigint);")},
            {"action": "ADD", "path": migration_path("V4__added.sql"),
             "newSha256": sha256(b"create table added (id bigint);")},
        ], package_changes)
        self.assertEqual(package_baseline, runner_baseline)
        self.assertEqual(package_candidate, runner_candidate)
        self.assertEqual(package_changes, runner_changes)
    def test_builder_marks_backend_only_change_false_and_runner_accepts_it(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            migrations = {"V1__baseline.sql": b"create table baseline (id bigint);"}
            package, baseline = build_package(
                root, migrations, migrations,
                baseline_entries={"BOOT-INF/classes/App.class": b"old"},
                candidate_entries={"BOOT-INF/classes/App.class": b"new"},
            )
            manifest = package_manifest(package)
            runner_manifest, _, _, runner_changes = run_runner_validation(
                root, package, baseline
            )

        self.assertFalse(manifest["databaseMigration"])
        self.assertFalse(runner_manifest["databaseMigration"])
        self.assertEqual([], runner_changes)

    def test_builder_marks_migration_change_true_and_runner_rejects_false_manifest(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            package, baseline = build_package(
                root,
                {"V1__baseline.sql": b"create table baseline (id bigint);"},
                {"V1__baseline.sql": b"create table baseline (id bigint, name varchar(32));"},
            )
            manifest = package_manifest(package)
            tampered = root / "migration-declared-false.zip"
            write_package_with_manifest(tampered, package, {**manifest, "databaseMigration": False})

            with self.assertRaisesRegex(upgrade_runner.UpgradeError, "databaseMigration=false"):
                run_runner_validation(root, tampered, baseline)

        self.assertTrue(manifest["databaseMigration"])


def migration_path(name):
    return f"BOOT-INF/classes/db/migration/{name}"


def sha256(content):
    return hashlib.sha256(content).hexdigest()


def write_jar(path, migrations, *, extra_entries=None):
    with zipfile.ZipFile(path, "w") as archive:
        for name, content in migrations.items():
            archive.writestr(migration_path(name), content)
        for name, content in (extra_entries or {}).items():
            archive.writestr(name, content)


def build_package(root, baseline_migrations, candidate_migrations, *, baseline_entries=None, candidate_entries=None):
    baseline = root / "baseline.jar"
    candidate = root / "candidate.jar"
    web_dir = root / "web"
    private_key = root / "private.pem"
    package = root / "package.zip"
    write_jar(baseline, baseline_migrations, extra_entries=baseline_entries)
    write_jar(candidate, candidate_migrations, extra_entries=candidate_entries)
    web_dir.mkdir()
    (web_dir / "index.html").write_text("<html></html>", encoding="utf-8")
    private_key.write_text("not used by this migration test", encoding="utf-8")
    arguments = [
        "create_upgrade_package.py", "--backend", str(candidate),
        "--current-backend", str(baseline), "--web-dir", str(web_dir),
        "--private-key", str(private_key), "--version", "V1.1.0",
        "--compatible-from", "V1.0.0",
        "--package-id", "package-123",
        "--change", "MODIFY:backend/security-alert-platform.jar:backend update",
        "--output", str(package),
    ]
    with mock.patch.object(sys, "argv", arguments), \
            mock.patch.object(create_upgrade_package, "validate_private_key"), \
            mock.patch.object(create_upgrade_package, "sign_manifest", return_value=b"x" * 64), \
            mock.patch.object(create_upgrade_package, "verify_signature"), \
            mock.patch.object(sys, "stdout", io.StringIO()):
        assert create_upgrade_package.main() == 0
    return package, baseline


def package_manifest(package):
    with zipfile.ZipFile(package) as archive:
        return json.loads(archive.read("manifest.json"))


def write_package_with_manifest(destination, source, manifest):
    with zipfile.ZipFile(source) as archive, zipfile.ZipFile(destination, "w", zipfile.ZIP_STORED) as target:
        for name in ("manifest.json", "manifest.sig", "backend/security-alert-platform.jar", "web.tar.gz"):
            content = json.dumps(manifest, sort_keys=True, separators=(",", ":")).encode("utf-8") if name == "manifest.json" else archive.read(name)
            target.writestr(name, content)


def run_runner_validation(root, package, baseline):
    workspace = root / f"workspace-{package.stem}"
    workspace.mkdir()
    request = {
        "packageId": "package-123",
        "targetVersion": "V1.1.0",
        "currentVersion": "V1.0.0",
    }
    with mock.patch.object(upgrade_runner, "verify_signature"):
        return upgrade_runner.extract_and_verify_package(
            upgrade_runner.Config.from_environment(), package, workspace, request, baseline
        )


if __name__ == "__main__":
    unittest.main()
