# Step 10I — Performed Procedures: Clinical Recording

## Implementation and scope

Verification resumed on 6 December 2026. Existing implementation was preserved. Backend implementation was already committed as `2fa4caa`; this verification adds security regression tests and replaces the earlier proposal document. Frontend integration remains in the working tree.

Performed procedures are separate clinical records, not planned items or billing records. No prices, invoices, payments, automatic plan progression, automatic consultation completion, or permission grants were added.

The approved policy permits authorized, reasoned COMPLETED → ENTERED_IN_ERROR correction after consultation completion or cancellation. It preserves original clinical content and never reopens the encounter. Ordinary creation, draft editing and procedure completion require STARTED or IN_PROGRESS consultation status. DRAFT records left in closed encounters remain read-only.

## API contract

Base: `/api/consultations/{consultationId}/performed-procedures`; every endpoint accepts effective `clinicId` query context. Platform users require explicit clinic context.

| Method/path | Behavior |
| --- | --- |
| GET base | Page, default page=0,size=20; maximum size=100 |
| GET /{id} | Authoritative record |
| POST base | Explicit DRAFT creation; 201 with saved record |
| PUT /{id} | Replace editable draft values; saved record response |
| POST /{id}/complete | Explicit completion; no request body |
| POST /{id}/entered-in-error | Correction body `{ "reason": "..." }` |

Draft body: `id` (stable client-generated UUID for creation/reconciliation), `procedureId`, nullable `treatmentPlanItemId`, `anatomicalScope` (TEETH/AREA/WHOLE_MOUTH), nullable `anatomicalSite`, nullable clinic-local `performedAt`, nullable `clinicalNotes`. Procedure identity and plan linkage cannot be replaced during editing. Clinic, patient, treating doctor and recording actor are not client-controlled.

Saved mutations require a quoted numeric `If-Match`, e.g. `"0"`. Missing: 428; malformed: 400; stale: 412. Invalid fields: 400; ineligible lifecycle/link or duplicate creation ID: 409. Missing/scoped-out records: 404. Existing authentication/authorization errors apply. All successful saved mutations increment version and return the record.

Rows contain id, clinicId, patientId, consultationId, procedureId, procedureName, procedureCode, treatmentPlanItemId, anatomicalScope, anatomicalSite, performedAt, doctorId, doctorName, clinicalNotes, status, version, createdAt, updatedAt, errorReason and errorAt. List envelopes contain content, page, size, totalElements and totalPages. Sorting is createdAt DESC, id DESC; result and count queries are clinic/consultation scoped. Doctor display names use a joined query.

## Authorization and validation

- Read: CONSULTATION_VIEW and CASE_SHEET_VIEW.
- All writes: both read permissions plus CONSULTATION_MANAGE and CASE_SHEET_EDIT.
- Creation also requires PROCEDURE_VIEW; a linked creation additionally requires TREATMENT_PLAN_VIEW.
- No role-name bypass, permission grant or authentication change.
- TenantClinicResolver supplies effective clinic. Consultation lookup is clinic scoped, and patient/doctor derive from that consultation. Treating doctor must be active and belong to the clinic at creation; it is displayed read-only, separately from the recording actor.
- Catalogue procedure must be active and clinic scoped. Name/code are saved snapshots; catalogue renaming does not rewrite prior performed records. Unpriced catalogue procedures are supported.
- Optional plan item must match the clinic, patient and procedure; neither parent nor item may be removed/cancelled, and parent cannot be DECLINED. A same-patient plan from an earlier encounter may be linked. Linkage does not advance plan or item status.
- Explicit anatomical selection is required in the UI. Teeth support unique permanent and primary FDI identifiers; area requires text. Notes maximum 10,000 Java characters; area maximum 255. Actual performed time must not be future and is mandatory for completion.
- Correction reason is mandatory, maximum 1,000 Unicode code points, using existing backend control-character validation.

## Transactions, concurrency and history

All writes lock the authoritative consultation row before lifecycle/version checks. Linked creation then locks the treatment-plan parent before checking eligibility and inserting the reference. No Case Sheet lock is acquired after the consultation lock; this avoids reversing the existing Case Sheet → Consultation order. Treatment Plan/item removal protection now includes performed references under existing plan locks. Completed and entered-in-error references remain protected.

Migration **V27__performed_procedures.sql** is additive: performed_procedure, performed_procedure_audit, foreign keys, status/site/time constraints, consultation pagination and optional-item indexes, immutable history triggers, completed-content protection and atomic INSERT/UPDATE audit capture. Audit contains actor, operation, timestamp, full before/after snapshots and correction reason. Physical deletion/truncation and audit modification are rejected. No older migration or existing clinical history was rewritten. Audit timestamp uses database CURRENT_TIMESTAMP; clinical timestamps use clinic-local time. There is no audit-history viewing UI in this phase.

Only isolated verification databases were used. No shared/production migration or deployment occurred. Normal application rollout must apply V27 through the existing Flyway process before using this feature.

## Frontend behavior

Consultation Detail embeds a compact Performed Procedures section with paginated records and one internal dialog for read/add/edit/review/completion/correction. It reuses existing authentication, effective clinic, catalogue, plan read APIs and modal controls. Patient/consultation/clinic/account changes invalidate pending responses and visible state. Unsaved exits require confirmation.

Submission is synchronously guarded. Saved records are reread before mutation; quoted version checks remain authoritative. Response identity/context/status are validated and followed by authoritative reread. Network/malformed outcomes trigger read-only reconciliation, never automatic write retry. Conflicts require renewed review. Successful actions close the dialog and refresh the list in place.

The catalogue uses the existing bounded 1,000-entry loader and shows up to 50 search matches; very large catalogues retain that limitation. Performed time currently uses manual clinic-local date/time entry. No separate clinician reassignment, ad-hoc catalogue creation, draft deletion, billing or plan lifecycle changes are included.

## Files

Backend:
- src/main/java/com/dentalclinic/performed/PerformedContracts.java
- src/main/java/com/dentalclinic/performed/PerformedController.java
- src/main/java/com/dentalclinic/performed/PerformedService.java
- src/main/java/com/dentalclinic/treatment/service/TreatmentPlanItemService.java
- src/main/java/com/dentalclinic/treatment/service/TreatmentPlanRemovalService.java
- src/main/resources/db/migration/V27__performed_procedures.sql
- src/test/java/com/dentalclinic/consultation/PerformedProcedureDatabaseTest.java
- docs/STEP-10I-PERFORMED-PROCEDURES.md

Frontend:
- src/features/performed-procedures/performed.ts
- src/features/performed-procedures/PerformedProcedures.tsx
- src/features/consultations/ConsultationDetailScreen.tsx
- tests/performed-procedures.test.ts

## Verification

- Previous broad backend run: 451 discovered, **327 passed, 124 opt-in skipped, zero failures/errors**. Command excluded OdontogramArchiveDatabaseTest, which needs its separate database configuration; that class is not claimed verified here.
- Treatment Plan item database/migration regression: **54 passed, zero failures/errors/skips** (52 + 2). Report separately, not as a deduplicated addition to broad-suite totals.
- Final PerformedProcedureDatabaseTest rerun: **53 passed, zero failures/errors/skips**, including inherited consultation lifecycle tests and two added correction authorization/isolation regressions; supersedes the previous 51-test run.
- Full frontend suite: **1,494 passed, zero failures/skips** (prior completed run).
- Resumed focused frontend suite: **28 passed, zero failures/skips**.
- Resumed TypeScript and Web export: passed. Export output is temporary, not deployed.
- Backend `verify -DskipTests` packaging: passed using target/10i-package-pom.xml and target/10i-package output. SHA256 comparison confirms the original target/dental-clinic-api-0.0.1-SNAPSHOT.jar was unchanged. Package verification does not claim to rerun tests.
- Lint: unavailable; package.json has no lint script. No dependency/configuration change was made to introduce one.
- Final git diff --check: passed in both repositories; new frontend files also checked for whitespace errors.
- Restricted-runner frontend attempt failed resolving the Windows user profile; the authorized normal-runner checks succeeded.

## Manual Web/iPhone/Android checklist

1. In an active consultation, add a standalone unpriced catalogue procedure; select teeth/area/whole-mouth explicitly, enter clinic-local actual time and notes. Save, reopen and verify saved values.
2. Link a matching same-patient plan item; verify plan statuses/totals remain unchanged. Confirm unrelated patient/clinic items are unavailable.
3. Edit a draft; cancel dirty changes and verify the warning. Complete through explicit review; ensure clinical fields become read-only and consultation remains unchanged.
4. Close the consultation. Confirm no add/edit/ordinary completion is available. With authorized capabilities, enter a completed record in error with a reason; verify original content remains and encounter stays closed.
5. Repeat with read-only/missing-write permissions. Attempt correction from a second clinic; verify denial and no cross-clinic content.
6. Open two tabs, edit the same draft and confirm stale save/completion requires reload. Simulate interrupted responses and use Check Latest; verify no repeated mutation.
7. Switch clinic/account or close the dialog during reads; ensure no stale patient data appears. Verify pagination, mobile keyboard/scrolling, readable wrapping, touch targets, browser Back, Escape and native Back.

Physical-device and interactive browser checks remain manual; automated tests do not establish visual/device verification. Remaining opt-in suites and the excluded archive test are explicitly unverified in this run. No billing, invoice or payment work was started.
