# Step 10J.2B.1 — Doctor Working Hours Backend

## Architecture and rules
Doctor schedules are separate from doctor professional-profile versions. Absence of a configuration row means FOLLOW_CLINIC_HOURS at version 0, for both existing and newly created doctors. Reads do not initialize rows. No operating days or times are invented.

CUSTOM_HOURS requires seven explicit Open/Closed days. The existing ScheduleValidation validator enforces five sessions maximum per day, minute precision, mandatory start/end, end strictly later than start, no overnight sessions, no duplicates/overlaps, and no sessions on closed days. Adjacent sessions are permitted. Saturday and Sunday follow identical rules to other days. Doctor validation uses the strict overload, not the legacy clinic oversized-day exception.

Following clinic hours stores no copied clinic sessions. Previously saved customDays remain stored but inactive when switching to FOLLOW_CLINIC_HOURS. Switching back requires explicitly submitting and validating all seven customDays. A follow-mode request must omit customDays; even an empty array is rejected rather than erasing retained data.

## Effective hours
EffectiveDoctorHours is a reusable side-effect-free weekly calculator. DoctorScheduleService supplies authorized doctor/clinic configuration.

- FOLLOW_CLINIC_HOURS returns the clinic's current weekly hours.
- CUSTOM_HOURS intersects every custom session with the clinic's sessions for that day, preserving clinic breaks.
- A closed clinic day or no intersection yields a closed effective day with no sessions.
- An unconfigured clinic yields effective.configured=false and an empty effective day list, not fabricated closed or 24/7 availability.
- Active custom sessions receive WITHIN_CLINIC_HOURS, PARTIALLY_OUTSIDE, OUTSIDE_CLINIC_HOURS or CLINIC_UNCONFIGURED indicators.
- Clinic changes never rewrite custom hours or increment the doctor schedule version. clinicVersion identifies the clinic configuration used.
- Intersections can produce more than five effective fragments; the five-session limit applies to configured doctor sessions.
- Times remain clinic-local wall times. The actual clinic timezone is returned; no UTC/date conversion occurs.

This is not a bookable-slot API. Holidays/closures, leaves, appointments, chairs, duration, date-specific DST resolution and inactive-doctor eligibility are deferred. doctorActive is returned; weekly hours do not authorize booking an inactive doctor.

## V32 migration
V32__doctor_working_hours.sql adds:

- Composite doctor identity/clinic uniqueness for scoped foreign keys.
- doctor_weekly_schedule: doctor/clinic, mode, retained custom JSON days, independent version and created/updated actor/time metadata.
- doctor_schedule_audit: before/after snapshots, doctor/clinic, actor and server timestamp; indexed by changed_at DESC, id DESC.
- An audit insertion trigger committed atomically with configuration writes. Audit update/delete/truncate and configuration delete/truncate are blocked.
- Dedicated permissions below.

No doctor, account, appointment or clinical record is rewritten. No backfill or manual initialization is needed. Earlier migrations remain unchanged. V32 was applied only to dental_clinic_v18_verification_10h2_10j2a, the isolated verification database. No shared/production migration or deployment occurred.

## Permissions
| Role | Read | Write |
| --- | --- | --- |
| SUPER_ADMIN / ADMIN | DOCTOR_SCHEDULE_VIEW and authorized clinic | VIEW plus DOCTOR_SCHEDULE_MANAGE |
| DOCTOR | ROLE_DOCTOR plus DOCTOR_SCHEDULE_SELF_VIEW; own doctor profile only | Never |
| RECEPTIONIST / ATTENDER | Never | Never |

V32 grants VIEW/MANAGE to administrative roles and SELF_VIEW to DOCTOR. Role alone grants nothing. Accidentally assigning permissions to receptionists/attenders cannot bypass the role policy. No Clinic Settings grants change.

The service checks permissions on every public method, including direct service calls. Ownership uses persisted doctor_profile.user_id and authenticated identity, never a submitted owner. Peer-doctor/cross-clinic/missing-doctor reads return generic 404. Insufficient permission returns standardized 403. Platform users must supply clinicId; bound users cannot select another clinic. Existing active-clinic policy applies. No contacts or full user entities are returned.

## API
- GET /api/doctors/{doctorId}/working-hours?clinicId={clinicId}
- GET /api/doctors/{doctorId}/working-hours/effective?clinicId={clinicId}
- PUT /api/doctors/{doctorId}/working-hours?clinicId={clinicId}

Both reads return the same coherent configured/effective envelope so consumers need not merge separate snapshots. No audit-read API is added.

Response fields: doctorId, clinicId, doctorName, doctorActive, mode, configurationSaved, customConfigured, customDays, clinicConfigured, clinicVersion, timezone, effective {configured, days, coverage}, version, canView, canManage.

Coverage items contain day, original session and coverage enum. In follow mode coverage is empty because retained custom hours are inactive.

`configurationSaved` means a doctor-specific configuration row exists, not that clinic hours are configured. `customConfigured` remains true for retained inactive custom hours. `effective.configured` is the authoritative indicator that a weekly result can be shown; an empty list with configured=false must not be interpreted as seven closed days. Days use MONDAY through SUNDAY enum values, sorted in weekday order. Times use the existing LocalTime JSON contract (for example `09:00:00` in responses); clients should parse times rather than assume a fixed string length. Seconds/nanoseconds other than zero are rejected on input.

Successful GET and PUT responses use HTTP 200. Version is returned in the JSON body, not an ETag header; clients construct the quoted If-Match value from it. clinicId is optional for a clinic-bound account and mandatory for a platform account. Missing platform clinic context returns 400; an inactive clinic returns 403. There is no pagination because the resource is a single seven-day configuration.

PUT requires quoted If-Match, initially `"0"`, then the returned version. Missing=428, malformed=400, stale=412. Semantic validation and malformed JSON/enums/time/UUID inputs return 400. Malformed binding is handled locally in the new controller; unrelated global error handling is unchanged. No automatic write retries.

Illustrative custom payload, never a preset:
```json
{
  "mode": "CUSTOM_HOURS",
  "customDays": [
    {"day":"MONDAY","open":false,"sessions":[]},
    {"day":"TUESDAY","open":true,"sessions":[{"start":"10:07","end":"13:23"}]},
    {"day":"WEDNESDAY","open":false,"sessions":[]},
    {"day":"THURSDAY","open":false,"sessions":[]},
    {"day":"FRIDAY","open":false,"sessions":[]},
    {"day":"SATURDAY","open":false,"sessions":[]},
    {"day":"SUNDAY","open":true,"sessions":[{"start":"09:00","end":"12:00"}]}
  ]
}
```
Follow payload:
```json
{"mode":"FOLLOW_CLINIC_HOURS"}
```

## Concurrency and clinical safety
Writes lock clinic, then doctor, then read/write configuration. The clinic lock follows existing clinic-hours locking and serializes clinic changes. Doctor locking protects concurrent first inserts and updates. Expected version is checked under lock; only one competing write for a given version succeeds. State and audit commit/rollback together.

Standalone reads use a repeatable-read transaction for a coherent clinic/custom snapshot. Writes return data while retaining the clinic lock. The precondition applies to doctor configuration, not clinic hours: effective hours intentionally use authoritative clinic configuration at read/save time.

Existing appointments are never cancelled, rescheduled, rewritten or retroactively blocked. Future availability work should flag out-of-hours existing bookings for authorized review while preserving them. Inactive doctors are never reactivated.

## Changed files for this step
- src/main/java/com/dentalclinic/doctor/scheduling/DoctorScheduleContracts.java
- src/main/java/com/dentalclinic/doctor/scheduling/EffectiveDoctorHours.java
- src/main/java/com/dentalclinic/doctor/scheduling/DoctorScheduleService.java
- src/main/java/com/dentalclinic/doctor/scheduling/DoctorScheduleController.java
- src/main/resources/db/migration/V32__doctor_working_hours.sql
- src/test/java/com/dentalclinic/consultation/DoctorScheduleDatabaseTest.java
- docs/STEP-10J-2B-1-DOCTOR-WORKING-HOURS-BACKEND.md

All prior working-tree changes were preserved. No frontend files changed during this step.

## Verification
- Final broader package run: 613 total, **471 passed, 142 skipped, 0 failures/errors**.
- DoctorScheduleDatabaseTest: 54 passed (24 new doctor-hours tests plus 30 inherited lifecycle regressions).
- ClinicScheduleDatabaseTest: 48 passed; DoctorManagementDatabaseTest: 58 passed.
- Covered default inheritance/provisioning, intersections and clinic changes, modes and retained custom data, seven-day validation, all five roles, ownership, isolation, HTTP errors, first-insert/update races, clinic-write serialization, audit immutability/rollback, inactive doctors, and unchanged appointments/clinical records.
- Initial focused run: 157 passed and one failure, malformed mode returning 500 through the existing global handler. Fixed in the new controller and verified by the final passing run.
- 142 opt-in tests skipped: OTP 7, Web sessions 13, Case Sheet entries 17 and migration 1, clinic integration 4, clinical visits 11, consultation discovery 12, Odontogram configuration 10 and mutation 20, Treatment Plan items 46 and migration 1.
- OdontogramArchiveDatabaseTest explicitly excluded because it requires a different dedicated fixture/database; this exclusion is additional to the 142 skips.
- Separate-output Maven package passed: target/10j2b1-verification/dental-clinic-api-0.0.1-SNAPSHOT.jar. Existing target, target/10j2a-verification and target/10j2a1-permissions artifacts preserved.
- Diff checks passed. No frontend checks or device/browser tests were performed for this backend-only step.

## Step 10J.2B.2 integration requirements
- Add the three new permission strings to the frontend allowlist when implementing the tab. This step intentionally leaves frontend permissions unchanged.
- Use runtime permissions and canManage; bind state to account, clinic and doctor and discard stale responses.
- Render implicit inheritance and an unconfigured clinic distinctly. Never display unconfigured as closed.
- Preserve retained customDays across mode changes; explicitly review and resubmit on switching back.
- Submit the exact reviewed doctor version. After 412 reload and require renewed review. Reconcile uncertain PUT outcomes by read, never automatic replay.
- Display coverage warnings without changing entered hours. Do not call effective weekly sessions bookable slots.
- Do not grant administrative Clinic Settings access to doctors just to show their own effective hours.

## Remaining limitations and manual checklist
Frontend UI, leaves and the appointment availability engine remain deferred. The optional database suites listed above were not run. No production/manual API deployment verification was performed.

## Final verification review — 8 December 2026
Reviewed the source, V32, API/controller mappings, service authorization, intersection calculator and stored Surefire XML reports. Confirmed 613 tests total, 142 skipped and zero failures/errors, and confirmed that the separate executable artifact includes the new classes and V32. No application changes were necessary on resume; successful tests were not rerun. Final tracked diff and new-file whitespace checks passed.

V32 is additive after V31 and depends on the existing V28 immutable-history function. Its composite doctor uniqueness is compatible with the existing primary-key uniqueness. No existing schedule row is migrated and no existing identifier changes. Deployment still requires the normal approved Flyway process; this resume did not connect to or migrate a database. Schema creation and adding the index/constraint can acquire database locks, so normal migration deployment planning still applies. All seven new files listed above must be included when committing this feature; they remain part of the uncommitted working tree.

Clinic-level serialization intentionally favors configuration consistency over concurrent administrator write throughput. Doctor versions do not assert an unchanged clinic version. Future availability implementation must additionally account for closures, leaves and doctor activation independently; it must not reuse administrative permission grants to expose configuration to scheduling users.

After an approved local startup, verify administrator read/save with valid clinic, doctor self-read and peer denial, receptionist/attender denial, foreign-clinic rejection, two-client stale-version handling, clinic changes reflected without custom-data changes, and existing appointments remaining unchanged.
