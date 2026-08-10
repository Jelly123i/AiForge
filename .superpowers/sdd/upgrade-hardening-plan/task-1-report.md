# Task 1 — Stage A Test Baseline

## Files changed

- `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/SoftwareUpgradeServiceTest.java`
  - Covers future heartbeat timestamps, malformed heartbeat JSON, and a heartbeat missing `at`.
  - Each case uses the existing service and JUnit temporary directory, asserts `runnerReady=false`, and asserts the blocking `UPGRADE_AGENT=FAIL` preflight check.
- `deploy/upgrade/test_upgrade_runner.py`
  - Uses only the standard library and a temporary ZIP/JAR fixture to exercise the public migration-hash and migration-diff functions.
  - Covers ADD, MODIFY, and DELETE actions across `V*.sql` and `R__*.sql` migrations.

No production Java or Python source files were changed by this task.

## TDD red evidence

Java command (with the prescribed JDK):

```powershell
$env:JAVA_HOME='C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\jdk-21.0.12+8'
& 'C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\apache-maven-3.9.9\bin\mvn.cmd' '-Dtest=SoftwareUpgradeServiceTest#futureRunnerHeartbeatBlocksPreflightAndCapabilities' test
```

Observed expected assertion failure: `expected: <true> but was: <false>` at `SoftwareUpgradeServiceTest.java:79`. This demonstrated that a future heartbeat is rejected. The assertion was then corrected to the required `false` expectation.

Python initially could not import the runner on Windows because `fcntl` is POSIX-only. The test module now supplies a test-only inert module only when `fcntl` cannot be imported; the migration functions under test do not use `fcntl`. After that fixture correction, the intentionally incorrect expected migration action failed against the real ZIP/JAR behavior; the expected action and lexical output order were corrected.

## Passing verification

Python command:

```powershell
& 'C:\Users\29875\.cache\codex-runtimes\codex-primary-runtime\dependencies\python\python.exe' -m unittest deploy/upgrade/test_upgrade_runner.py -v
```

Result: `Ran 1 test ... OK`.

`pytest` is not installed in the bundled Python (`No module named pytest`), so `unittest` was used as permitted by the brief.

Java command:

```powershell
$env:JAVA_HOME='C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\jdk-21.0.12+8'
& 'C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\apache-maven-3.9.9\bin\mvn.cmd' '-Dtest=SoftwareUpgradeServiceTest' test
```

Result: `Tests run: 14, Failures: 0, Errors: 0, Skipped: 0`; Maven `BUILD SUCCESS`.

## Commit

Test baseline commit hash: `ec9f85d181e50271ac5d9861f9f4fd8acab59558`.

## Concerns

- The worktree already contained uncommitted production-source changes in `SystemMaintenanceService.java` and `SoftwareUpgradeService.java`. They were deliberately left unstaged and excluded from this task's commit.
- Java emitted pre-existing/toolchain warnings about dynamic agents, Commons Logging, and annotation processing; Maven still completed successfully.
