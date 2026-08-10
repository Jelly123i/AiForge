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
import upgrade_runner


class DatabaseMigrationChangesTest(unittest.TestCase):
    def test_detects_added_modified_and_deleted_versioned_and_repeatable_migrations(self):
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

            changes = upgrade_runner.database_migration_changes(
                upgrade_runner.jar_database_migration_hashes(baseline),
                upgrade_runner.jar_database_migration_hashes(candidate),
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
        ], changes)


def migration_path(name):
    return f"BOOT-INF/classes/db/migration/{name}"


def sha256(content):
    return hashlib.sha256(content).hexdigest()


def write_jar(path, migrations):
    with zipfile.ZipFile(path, "w") as archive:
        for name, content in migrations.items():
            archive.writestr(migration_path(name), content)


if __name__ == "__main__":
    unittest.main()
