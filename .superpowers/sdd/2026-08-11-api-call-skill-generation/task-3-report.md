# Task 3 Report

- Implemented persisted generated Skills with the `sec_generated_skill` H2/MySQL schema, entity, mapper, list/detail, replacement-aware generation, soft delete, and ZIP download endpoints.
- Generation and delete routes require `ADMIN`; list, detail, and download rely on the existing authenticated-request policy.
- Stored files are re-sanitized before persistence and again before ZIP creation; only environment-variable names are stored.
- Added controller and service tests for authentication/authorization, missing sources, running runs, duplicate/replacement, and ZIP ordering/content type.

## Verification

- `git diff --check` passed.
- Focused Maven tests could not run because neither `mvn`/Maven wrapper nor `java` is installed in this worktree environment.

## Fix round 1

- Added a database-enforced unique source constraint in both schema variants.
- Wrapped both persisted-generation entry points in transactions and converted concurrent duplicate-key inserts to the same 409 `BusinessException` as normal duplicate detection. A concurrent `replace=true` insert re-reads and updates the winner.
- Added a focused duplicate-key regression test.

## Fix round 2

- Added Flyway `V3__generated_skill_source_unique.sql`, which applies the named source uniqueness constraint to the already bootstrapped table. Fresh schemas keep only an ordinary source index so the migration owns that constraint.
- Rebuilding a soft-deleted source now revives and overwrites the prior row, so its stable source uniqueness constraint does not block the lifecycle.
- Added regression coverage for source revival and for the fresh-schema/Flyway unique-constraint definitions.

## Fix round 3

- Changed V3 to a portable version marker; `GeneratedSkillSchemaInitializer` now performs the source uniqueness upgrade after bootstrap schema initialization.
- The initializer detects existing equivalent/named unique indexes, keeps the newest row for each source (preferring non-deleted rows), removes older duplicates, and creates the constraint only when required.
- Added focused initializer coverage for duplicate cleanup and constraint creation.

## Fix round 4

- Tightened unique-index detection to accept only the exact two-column, case-insensitive source key; named or supersets such as `(source_type, source_id, deleted)` no longer suppress constraint enforcement.

## Fix round 5

- Normalized JDBC metadata column names with `Locale.ROOT` so source-key detection is unaffected by the server default locale.
