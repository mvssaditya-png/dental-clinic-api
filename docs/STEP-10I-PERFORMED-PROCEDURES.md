# Step 10I - Performed Procedures

## Status: architecture inspection; implementation pending correction policy

Inspected on 23 November 2026. Both repositories were clean at the start. No application, migration, permission, database or frontend changes have been made for this step. This document records findings before implementation; proposed contracts below are not implemented APIs.

## Existing architecture

- `treatment/entity/ProcedureMaster.java` is the existing clinic-scoped catalogue. It has stable ID/code, name, description, default notes and active status. It has no tooth-required classification. Catalogue pricing must not enter performed-procedure storage or validation.
- `treatment/entity/TreatmentPlanItem.java` records planned work and price/name snapshots. Its status is not evidence of a separately recorded performed procedure. No performed-procedure entity, table or controller currently exists.
- Consultation already supplies authoritative clinic, patient, appointment and doctor relationships. A new performed record can reference the consultation and derive its patient/clinic rather than trusting submitted identities. A nullable plan-item reference supports work without any plan.
- `ConsultationLifecycleGuard` provides database-backed consultation locks. `ConsultationService.updateStatus` takes Case Sheet then Consultation locks. New writers must not acquire those locks in reverse order or silently reopen terminal consultations.
- Case Sheet entry mutations currently require an active consultation and DRAFT Case Sheet. There is no existing entered-in-error exception after consultation closure.
- Case Sheet finalization and consultation completion do not require performed procedures. Keep these rules unchanged, including the finalization-time treatment-decision evidence from Step 10H.5.
- `RemovalReasonValidator` provides existing Unicode-aware, 1,000-code-point reason validation. Quoted If-Match handling already distinguishes 428 missing, 400 malformed and 412 stale versions.
- Treatment Plan/item soft-removal services explicitly enumerate protected downstream tables. New performed references must be considered in these checks under the same parent locks; foreign keys alone do not prevent soft removal.
- Existing clinic timezone configuration defaults to Asia/Kolkata. Performed date/time must be represented and validated as clinic-local clinical time without browser UTC date shifts.

## Proposed narrow implementation

### Data and lifecycle

Next available migration is V27 (latest existing migration: V26).

Create a separate clinic-scoped performed-procedure table and immutable audit events. Persist consultation/patient/clinic, catalogue reference and immutable name/code snapshot, optional plan-item reference, tooth/area, performed date/time, treating doctor, notes, DRAFT/COMPLETED/ENTERED_IN_ERROR status, actor/timestamps and version. No prices or billing fields.

Create DRAFT explicitly; edit DRAFT with quoted If-Match; complete only through an explicit confirmed transition with actual performed time. Completed clinical values remain immutable. Entered-in-error retains the original record and appends actor/time/reason evidence. No physical deletion or automatic plan/item status changes.

Use the current catalogue, including unpriced procedures. Require an explicit anatomical scope: tooth/teeth with validated identifiers, an anatomical area, or a clearly selected whole-mouth/non-tooth scope. Do not guess clinical applicability from catalogue names. Catalogue renames must not change saved snapshots.

### Authorization and identity

Reuse existing runtime authorities, not role names or new grants. Proposed read gate: CONSULTATION_VIEW plus CASE_SHEET_VIEW. Proposed write gate: CONSULTATION_MANAGE plus CASE_SHEET_EDIT. Catalogue browsing separately requires PROCEDURE_VIEW; linked-plan selection requires TREATMENT_PLAN_VIEW. Seeded RECEPTIONIST/ATTENDER do not have the proposed write combination.

Resolve clinic through TenantClinicResolver. Server derives the recording actor. Use the consultation's verified treating doctor for the initial narrow workflow, displaying that identity read-only; do not confuse recording staff with treating clinician. Supporting a different treating clinician would need explicit clinic-valid selection and authorization rules.

### Proposed API family

- GET/POST `/api/consultations/{consultationId}/performed-procedures`
- GET/PUT `/api/consultations/{consultationId}/performed-procedures/{id}`
- POST `.../{id}/complete`
- POST `.../{id}/entered-in-error`

Use effective clinic context, deterministic server pagination and existing error conventions. Mutations of saved records require quoted If-Match. Create needs a stable request identifier/uniqueness constraint to reconcile uncertain creation without repeating the write. Final request/response DTOs remain to be implemented and documented.

Validate optional plan-item references against the same clinic and patient, nonremoved parent/item and eligible clinical state. A prior consultation's plan may cover later delivered work; it must not be mistaken for the current performed encounter. Lock linked plan before item to coordinate removal. Preserve a snapshot and never update the planned item implicitly.

### Frontend integration

Add one compact section to `ConsultationDetailScreen.tsx`, using existing ActionButton, feedback, modal, authenticatedRequest and selected-clinic conventions. Keep local form/navigation within that section. Reuse catalogue fetch/search with the existing 1,000-entry bound, but ignore price eligibility. Separate review and explicit completion/error confirmation. Preserve unsaved changes and block blind retries after uncertain mutations; read-only reconciliation must confirm saved state.

No performed records remains a valid, completable consultation. NOT_REQUIRED/DEFERRED treatment decisions must not hide recording functionality.

## Policy decision requested

Existing terminal-consultation rules do not provide a correction exception. The user has been asked whether a COMPLETED performed procedure may be marked ENTERED_IN_ERROR after the parent consultation is COMPLETED or CANCELLED:

1. Allow only a reasoned, versioned, audited correction; retain all original clinical values and never reopen the consultation.
2. Preserve strict terminal immutability and deny all modifications after closure.

No answer has been assumed. This determines backend authorization/lifecycle validation, frontend eligibility and concurrency tests. Ordinary creation, draft editing and procedure completion would remain restricted to active consultations under either choice.

## Required verification after implementation

Isolated PostgreSQL tests: standalone and plan-linked recording, invalid/cross-clinic identities, anatomical scopes, snapshots after catalogue rename, lifecycle transitions, terminal correction policy, append-only audit/rollback, simultaneous edit/complete/error operations, expected-version failures, completion races, duplicate creation reconciliation, downstream removal races, authority enforcement and zero-procedure consultation completion.

Frontend tests: permission/lifecycle gating, actual saved values, catalogue selection without pricing, optional plan link, validation, confirmation, duplicate prevention, uncertain outcomes, clinic/account switching, unsaved navigation and responsive controls. Run available suites, TypeScript, Web export, diff checks and separate-output backend packaging without replacing the running JAR.

## Validation and limitations at this checkpoint

No implementation tests/builds were run because only source inspection and this document were completed. No databases were accessed or migrated. No deployment, invoices, payments, performed records or permission changes were made. Full implementation and its final file/test report remain pending; this is not a completion report.
