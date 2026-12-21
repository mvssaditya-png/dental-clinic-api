# Step 10J.3A — Doctor Leaves & Unavailability Backend

## Scope and architecture

Backend-only, additive implementation. No appointment booking, slot generation, consultation, doctor-hours, clinic-hours, authentication, or frontend behavior is changed. No shared/application/production database was migrated, and the running JAR was not replaced.

The V4 `doctor_availability_exception` table is a legacy schema without a current Java API. It mixes AVAILABLE and UNAVAILABLE exceptions and has no cancellation/version/audit contract. It is preserved without copying, rewriting, or interpreting its rows. This feature uses a separate unified, versioned leave model; future availability integration must explicitly assess any legacy exception data before using it.

## Migration V33

`V33__doctor_unavailability.sql` adds:

- `doctor_unavailability`: immutable identity/creator, clinic+doctor composite foreign key, type/date/time constraints, ACTIVE/CANCELLED state, version, actor metadata, original requested dates and effective local interval.
- `doctor_unavailability_preview`: opaque UUID, actor/clinic/doctor/record/version-bound proposal and appointment snapshot, 15-minute expiry, transactional single consumption.
- `doctor_unavailability_audit`: database-triggered CREATED/MODIFIED/CANCELLED snapshots; application-added IMPACT_ACKNOWLEDGED event in the same transaction. Immutable UPDATE/DELETE/TRUNCATE guards; physical deletion/truncation of leave records prohibited.
- Clinic/doctor/range, active-range, preview-expiry and deterministic audit ordering indexes.
- Three dedicated permissions and default role grants below. Existing grants are unchanged.

There is no leave-duration business maximum, default leave, weekend assumption, or backfill. Reasons are trimmed and limited to 2,000 characters. Existing migrations V32 and earlier are unchanged.

## Permissions and isolation

| Role | Read | Create/edit/cancel |
| --- | --- | --- |
| SUPER_ADMIN / ADMIN | `DOCTOR_UNAVAILABILITY_VIEW` | VIEW plus `DOCTOR_UNAVAILABILITY_MANAGE` |
| DOCTOR | `DOCTOR_UNAVAILABILITY_SELF_VIEW`, persisted doctor.user_id must match authenticated user | Never |
| RECEPTIONIST / ATTENDER | Never | Never |

Role restrictions and effective runtime authorities are enforced at service entry on every call. `TenantClinicResolver` resolves active clinic context. Platform users require explicit clinic context. Missing/foreign doctors or leave records, and another doctor's self-read request, return 404. No client creator or actor identity is accepted. Ordinary appointment permissions never grant access to private leave reasons. Doctors Management access is not broadened.

Impact preview additionally requires `APPOINTMENT_VIEW`. Saving affected appointments also requires that permission. Impact rows expose only appointment ID/number, date, times and status, without patient names, contact information or clinical data. Existing authorized appointment APIs can resolve further details.

## API contracts

Base: `/api/doctors/{doctorId}/unavailability`. Every endpoint accepts optional `clinicId` query context (required for platform users).

| Method/path | Contract |
| --- | --- |
| GET base | `page=0`, `size=20` (1–100), optional `fromDate`, `toDate`, `status=ACTIVE\|CANCELLED` |
| GET `/{id}` | One scoped leave record |
| POST `/impact-preview` | `{proposal, recordId?, version?}`; omit recordId/version for create; both required for edit preview |
| POST base | `{proposal, previewId?, acknowledgeImpact:false}`; returns 201 with saved record |
| PUT `/{id}` | Same save body; requires quoted `If-Match: "1"` |
| POST `/{id}/cancel` | `{reason}`; requires quoted If-Match |

Proposal example (dates are illustrative; no defaults are created):

```json
{
  "type": "PARTIAL_DAY",
  "startDate": "2027-01-12",
  "endDate": "2027-01-12",
  "startTime": "14:07",
  "endTime": "16:23",
  "reason": "Unavailable"
}
```

Types: FULL_DAY (one date), MULTI_DAY (strictly more than one date, inclusive boundaries), PARTIAL_DAY (one date). Full-day types require null/omitted time fields. Partial-day times use minute precision and strictly increasing same-day local times; adjacent ranges are allowed.

Record fields: `id, clinicId, doctorId, type, startDate, endDate, startTime, endTime, reason, status, version, createdBy, createdAt, updatedBy, updatedAt, cancellationReason, cancelledBy, cancelledAt, effectiveFrom, effectiveUntil, classification, timezone`. Actor metadata uses IDs; no identity lookup or private contact exposure is added. Audit metadata timestamps are instants; effective bounds are clinic-local date-times.

List response: `{content, page, size, totalElements, totalPages}`. Sort: `start_date DESC, id DESC`. Filters intersect original requested date ranges (`endDate >= fromDate`, `startDate <= toDate`), including records beginning before the selected interval. Single-ended filters work. Empty/out-of-range pages return empty content and accurate totals.

Preview response: `{previewId, expiresAt, appointments, acknowledgementRequired}`. Appointment row: `{appointmentId, appointmentNumber, date, startTime, endTime, status}`.

Errors use existing structured exception handling: 400 invalid input/types/ranges/pagination or malformed If-Match; 403 forbidden; 404 unavailable scoped resource; 409 overlap/inactive doctor/terminal or elapsed leave/missing acknowledgement/stale preview; 412 stale version; 428 missing If-Match. No automatic retry of writes is appropriate.

## Date/time and lifecycle semantics

- Clinic timezone is authoritative (existing Asia/Kolkata fallback where unset). All seven days have identical rules; clinic closures and nonworking days do not prevent recording leave.
- Past start dates are rejected. Same-day partial starts already elapsed are rejected.
- Same-day full-day leave takes effect at the server's current clinic-local time, without claiming historical coverage before creation.
- Original date/time fields remain on cancellation. Upcoming cancellation produces an empty effective interval. Ongoing cancellation retains its elapsed interval and ends the remaining coverage at cancellation time. Cancellation is permitted even if the doctor has since become inactive.
- Ordinary modification requires an active doctor and a not-yet-started ACTIVE record. Ongoing records cannot be edited to rewrite elapsed coverage. Past records cannot be edited or cancelled.
- PAST/ONGOING/UPCOMING is derived at read time from the effective interval, never maintained by jobs. Lifecycle status remains independently ACTIVE/CANCELLED.
- Overlap uses half-open effective intervals `[from, until)`, restricted to ACTIVE records of the same doctor and clinic. Cancelled records do not block replacements. No working-hours expansion or availability calculation occurs here.

## Appointment impact workflow

1. Administrator prepares a proposal and requests preview, passing target identity/version for an edit.
2. Server validates the proposal and returns a persisted, actor-bound snapshot with a 15-minute expiry.
3. Administrator explicitly acknowledges affected appointments and submits the unchanged proposal, previewId and reviewed version.
4. Under transaction locks, save re-queries actionable intersecting appointments and compares the complete canonical snapshot with the preview. Any addition/removal, time or status change, changed proposal/target/version, different actor, consumed token or expiry requires a fresh preview. `acknowledgeImpact=true` alone cannot bypass this.
5. Mutation, preview consumption, triggered audit and acknowledgement evidence commit atomically. Failed writes roll back preview consumption too.

Actionable rows exclude COMPLETED, CANCELLED, NO_SHOW and RESCHEDULED and require appointment end after current clinic-local time. A running slot that has not ended is included. Historical expired slots are excluded. Appointments are never changed by this feature.

An empty current impact permits save without a preview. If a supplied empty preview now has appointments, it is stale and fails. Preview data is private and has no list/read API. Expired preview rows remain inert; operational retention/cleanup can delete expired preview rows, but must never delete leave or audit records. Automatic cleanup is not included.

## Concurrency guarantees and deferred booking limitation

Mutation/preview lock order: clinic row → doctor row → scoped leave/preview operations. The doctor lock serializes concurrent leaves, overlaps, profile deactivation, and existing appointment insert/reassignment triggers. Expected leave versions are checked under that lock. The database guard also checks overlap and immutable identity/version transitions; audit is trigger-backed. Reads of paginated count/content use a repeatable snapshot.

No appointment row locks are acquired because existing appointment/clinical paths may acquire doctor locks after appointment locks; reversing that order risks deadlocks. Existing in-place appointment time/status updates do not universally share the doctor lock. Impact reflects the final transactional re-query, but a concurrent in-place update after that query, or a booking that obtains the doctor lock after leave commits, is **not prevented**. Later booking/rescheduling enforcement must share a consistent locking/availability protocol. This step does not claim serializable protection against all appointment changes, nor that new appointments are blocked during leave.

The clinic lock is deliberately consistent with existing scheduling writes; it serializes leave writes across doctors in a clinic. Read operations do not take that lock. No appointment or consultation lifecycle code is modified.

## Changed files

- `src/main/java/com/dentalclinic/doctor/unavailability/UnavailabilityContracts.java`
- `src/main/java/com/dentalclinic/doctor/unavailability/DoctorUnavailabilityController.java`
- `src/main/java/com/dentalclinic/doctor/unavailability/DoctorUnavailabilityService.java`
- `src/main/resources/db/migration/V33__doctor_unavailability.sql`
- `src/test/java/com/dentalclinic/consultation/DoctorUnavailabilityDatabaseTest.java`
- This report.

## Verification

Initial focused PostgreSQL run: 57 passed, zero failed/skipped (27 feature tests plus 30 inherited lifecycle regression tests).

Final expanded run and executable packaging: **682 discovered, 540 passed, 142 opt-in skipped, 0 failures, 0 errors**. The final DoctorUnavailabilityDatabaseTest has **69 passing tests: 39 leave-specific tests and 30 inherited clinical lifecycle regressions**. Additional passing classes include DoctorScheduleDatabaseTest 54, ClinicScheduleDatabaseTest 48, DoctorManagementDatabaseTest 58, AppointmentLookupServiceTest 5, ConsultationLifecycleDatabaseTest 30, PerformedProcedureDatabaseTest 53 and TreatmentDecisionDatabaseTest 49. Inherited tests are included in totals, not claimed as distinct new feature cases.

Skipped opt-in suites: OTP security 7, Web sessions 13, Case Sheet entries 17 and migration 1, Clinic database integration 4, Clinical Visits 11, Consultation Discovery 12, Odontogram configuration 10 and mutation 20, Treatment Plan items 46 and migration 1. These require their separate environment/fixture settings. **OdontogramArchiveDatabaseTest was explicitly excluded**, beyond those 142 skips, because it requires its own isolated database fixture. No claim is made that these skipped/excluded tests ran.

Verification command used a temporary POM changing only the build directory, with `-Dtest=*,!OdontogramArchiveDatabaseTest package` and `CONSULTATION_LIFECYCLE_TEST_DATABASE=true`. That temporary POM was removed afterward. Reports are in `target/10j3a-verification/surefire-reports`; build log is `%TEMP%/doctor-leave-package.log`. The JAR manifest has Spring Boot JarLauncher and DentalClinicApiApplication as its start class. Final tracked/untracked whitespace checks passed.

Only isolated `dental_clinic_v18_verification_10h2_10j2a` is used. No application/shared/production database access is needed. Build output: `target/10j3a-verification`; main target JAR remains unchanged.

V33 applied successfully through Flyway in that isolated database. The preserved main JAR SHA-256 is `3BDABD2056E4C08E38A7B015B7BEE45A193A52EF4D93EC55E6C5E0DAC803AB12`.

## Frontend integration and manual checklist

- Recognize the three new runtime permissions; distinguish admin management from doctor self-read. Do not grant directory or appointment access merely to display leave.
- Use effective clinic context, and clear data on account/clinic/permission changes. Keep reasons private.
- Retain version with the form; send exact quoted If-Match on update/cancel. On 412 reload and require renewed review. On uncertain outcome reconcile through GET, never automatically repeat a mutation.
- Show original dates, cancellation metadata and derived timing independently. Disable ordinary edits after effective start; allow reasoned remaining-time cancellation until effective end.
- Preview with the exact form proposal. Display impacted appointment references using authorized navigation. Require explicit acknowledgement. Refresh preview on 409 or form edits. No automatic appointment changes.
- Verify admin/super-admin create/edit/cancel; doctor own-only viewing; receptionist/attender denial; cross-clinic/platform context; today/full-day and future/partial leave; ongoing cancellation; adjacent ranges; stale version/preview; pagination intersection.
- Confirm existing appointment booking behavior remains unchanged and communicate that booking enforcement is deferred.

No browser, iPhone or Android UI verification is claimed: this step implements no UI. No deployment or backend restart was performed.
