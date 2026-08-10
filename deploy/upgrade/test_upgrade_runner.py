import hashlib
import sys
import tempfile
import types
import unittest
import zipfile
from pathlib import Path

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
        self.assertEqual(bool(package_changes), bool(runner_changes))

    def test_package_builder_and_runner_keep_backend_only_changes_outside_database_migration_path(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            baseline = root / "baseline.jar"
            candidate = root / "candidate.jar"
            migrations = {"V1__baseline.sql": b"create table baseline (id bigint);"}
            write_jar(baseline, migrations, extra_entries={"BOOT-INF/classes/App.class": b"old"})
            write_jar(candidate, migrations, extra_entries={"BOOT-INF/classes/App.class": b"new"})

            package_changes = create_upgrade_package.database_migration_changes(
                create_upgrade_package.jar_database_migration_hashes(baseline),
                create_upgrade_package.jar_database_migration_hashes(candidate),
            )
            runner_changes = upgrade_runner.database_migration_changes(
                upgrade_runner.jar_database_migration_hashes(baseline),
                upgrade_runner.jar_database_migration_hashes(candidate),
            )

        self.assertEqual([], package_changes)
        self.assertEqual(package_changes, runner_changes)
        self.assertFalse(bool(package_changes))
        self.assertFalse(bool(runner_changes))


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


if __name__ == "__main__":
    unittest.main()
