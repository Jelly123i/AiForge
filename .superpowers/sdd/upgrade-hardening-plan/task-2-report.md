# Task 2 Report - Recovery and Path Hardening

## Result

- Added a regression test documenting that a relative `dataDir` is resolved from the process working directory and cannot be redirected by an arbitrary heartbeat path. The deterministic root protection is present in the baseline; it is not a Task 2 production-code change.
- Added recovery coverage proving a terminal job releases its durable active-job lock during reconciliation.
- Added explicit coverage that a missing runner heartbeat fails closed for both capabilities and the `UPGRADE_AGENT` preflight check.
- The recovery implementation for orphan locks, abandoned staging, and interrupted running jobs was already present and remains covered by the focused service test suite.

## TDD evidence

1. Added `relativeDataDirectoryUsesDeterministicWorkingDirectoryInsteadOfHeartbeatPath`.
2. Ran the focused test while the shared worktree contained an uncommitted heartbeat-path redirection. It failed as expected: the expected working-directory root was `.../security-alert-platform/data/maintenance`, but the actual root was the unrelated heartbeat parent `.../Temp/junit.../unrelated`.
3. Confirmed the baseline deterministic `dataDir` resolution after that uncommitted deviation was removed. No Task 2 commit includes a production-code repair for this behavior.
4. Re-ran the full service suite successfully.
5. Added `missingRunnerHeartbeatBlocksPreflightAndCapabilities` and ran it in isolation before changing production code. It passed: the baseline `runnerHeartbeat()` implementation already treats a missing non-regular file as unavailable, so no production change was needed or included for this case.

## Verification

- `JAVA_HOME=C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\jdk-21.0.12+8; C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\apache-maven-3.9.9\bin\mvn.cmd -Dtest=SoftwareUpgradeServiceTest test`
  - PASS: 16 tests, 0 failures, 0 errors, 0 skipped.
- `JAVA_HOME=C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\jdk-21.0.12+8; C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\apache-maven-3.9.9\bin\mvn.cmd -Dtest=SoftwareUpgradeServiceTest#missingRunnerHeartbeatBlocksPreflightAndCapabilities test`
  - PASS: 1 test, 0 failures, 0 errors, 0 skipped; verifies existing baseline behavior.
- `JAVA_HOME=C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\jdk-21.0.12+8; C:\Users\29875\Documents\安擎 API 适配平台\tmp\toolchain\apache-maven-3.9.9\bin\mvn.cmd -Dtest=SoftwareUpgradeServiceTest test`
  - PASS: 17 tests, 0 failures, 0 errors, 0 skipped.
- `git diff --check`
  - PASS: no whitespace errors.

## Changed files

- `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/SoftwareUpgradeServiceTest.java`
- `.superpowers/sdd/upgrade-hardening-plan/task-2-report.md`

## Commit

- `ac0e4eff1af6f914f4746eb89170db0f818a4023` (`test: cover upgrade recovery path safeguards`)
- `938394793e75b1aeea3c35b9ba365389f70290ed` (`test: cover missing upgrade heartbeat`)
- This documentation correction is captured in the present commit.

## Concerns

- The shared worktree contains unrelated unstaged changes in `SystemMaintenanceService.java` and heartbeat logging changes in `SoftwareUpgradeService.java`; neither is included in this task commit.
- Maven emits pre-existing compiler/deprecation and runtime agent warnings; the requested tests pass.
