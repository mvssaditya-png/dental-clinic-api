# Step 10J.4A — Appointment Availability Engine Backend

Implementation review: 20 December 2026. Backend only; frontend integration is Step 10J.4B.

## Architecture and calculation

`AppointmentAvailabilityService` is the centralized discovery/enforcement service. It loads one clinic/doctor/date snapshot and reuses `EffectiveDoctorHours.resolve` for FOLLOW_CLINIC_HOURS and CUSTOM_HOURS intersection. It subtracts clinic closures, effective doctor leave intervals and blocking appointments before generating slots. Interval work is in `AvailabilityIntervals`; there are no per-slot database queries.

All seven weekdays are equal. No working days or hours are seeded. Missing clinic weekly configuration returns `configured=false`, no slots and SCHEDULE_NOT_CONFIGURED. Closed clinic days and custom doctor days without an intersection are distinguished. Multiple sessions remain separate, including adjacent sessions: a booking cannot span a configured session boundary. Existing date-specific clinic closures support one full or partial date per record; multiple-day clinic closures are represented by separate dated records, not an invented range API.

Overlap is half-open `[start,end)`. Adjacent appointments do not conflict. Original appointment blocking semantics are retained: CANCELLED, RESCHEDULED and NO_SHOW do not block; all other statuses, including COMPLETED, block their recorded interval. Appointment impact previews intentionally retain their existing different definition of actionable appointments, excluding completed visits.

Doctor leave uses `effective_from/effective_until`, including retained elapsed coverage from cancelled ongoing leave. Upcoming cancelled leave has an empty interval and contributes no block. Released future time is available again. Private leave reasons and appointment/patient identifiers are never returned by availability.

Clinic-local timezone is used throughout, with the existing Asia/Kolkata fallback only for a null clinic timezone. Elapsed starts and past dates are excluded. Ambiguous/nonexistent local times and intervals spanning an offset transition are rejected rather than silently choosing an offset. Whole-minute precision is required for new/changed reservations. Overnight appointments remain unsupported.

## Approved duration semantics

Start and end times are the authoritative reservation. `estimatedDurationMinutes` remains independent metadata; a shorter or longer estimate neither changes the booked interval nor causes rejection. If omitted on creation, the existing behavior still fills the estimate from the actual interval. Reservation changes preserve existing estimate metadata. Availability `durationMinutes` means the actual proposed booking length; the whole duration must fit in one remaining continuous session. It need not equal or be divisible by the slot interval, and is never rounded.

Supported actual durations are 1–1439 whole minutes, subject to same-day session boundaries. Slot starts align to clinic-local midnight. Supported slot intervals are 5, 10, 15, 20, 30 and 60 minutes. Missing slot configuration means effective interval 15 and version 0; reads do not create a row.

## Availability API

`GET /api/appointments/availability?clinicId=...&doctorId=...&date=YYYY-MM-DD&durationMinutes=30&excludeAppointmentId=...`

- Doctor, date and duration are required. Clinic is optional only for a clinic-bound user; platform users must explicitly select a clinic.
- A single date is supported, calendar years 1–9998. No monthly/range aggregation is introduced.
- Exclusion is optional and requires APPOINTMENT_EDIT in addition to viewing. The appointment must be in the authorized clinic, SCHEDULED, and without a consultation. Doctor self-scope applies to both the excluded reservation and target doctor. No arbitrary ID can suppress another clinic's conflict.
- Read transaction uses a repeatable snapshot. Results are advisory and never reserve a slot.

Response fields:

```text
clinicId, doctorId, date, timezone, durationMinutes, slotIntervalMinutes,
configured, effectiveSessions: [{start,end}], slots: [{start,end}], reasons: [code]
```

Times use existing LocalTime serialization. `effectiveSessions` describes weekly intersection before date-specific subtraction; only `slots` are advisory bookable candidates. Slots are ascending, at most 288 for the minimum interval, with no pagination. Empty slots are not an API failure.

Reasons: SCHEDULE_NOT_CONFIGURED, INACTIVE_DOCTOR, PAST_DATE, CLINIC_CLOSED, DOCTOR_NOT_WORKING, DOCTOR_UNAVAILABLE, NO_REMAINING_AVAILABILITY. A partially blocked day that cannot fit the requested duration can return NO_REMAINING_AVAILABILITY. Invalid duration is a 400 error rather than an empty configuration.

## Slot configuration API

`GET /api/clinics/{clinicId}/operating-configuration/slot-interval`

`PUT /api/clinics/{clinicId}/operating-configuration/slot-interval`

PUT body: `{"slotIntervalMinutes":15}`. Requires quoted `If-Match`, initially `"0"`. Response: `{clinicId,slotIntervalMinutes,version}`. Missing precondition=428, malformed=400, stale=412. Save increments version and appends configuration audit atomically. Existing appointments are not rewritten or revalidated by a configuration save.

## Reservation update API

`PUT /api/appointments/{id}/reservation`

Body:

```json
{
  "clinicId": "<authorized clinic UUID>",
  "doctorId": "<target doctor UUID>",
  "appointmentDate": "2027-01-12",
  "startTime": "10:00",
  "endTime": "10:37"
}
```

Dates/times above are illustrative, never defaults. Requires APPOINTMENT_EDIT and quoted `If-Match` from the appointment response's new additive `reservationVersion` field. Missing=428, malformed=400, stale=412. Only unstarted SCHEDULED appointments without a consultation are eligible. The full replacement reservation is validated. Same fields with the current version are a no-op. Identity, patient, estimate, reason, chair, department and SCHEDULED status are preserved. If a chair exists, its conflicts are also checked. Response uses the existing AppointmentResponse plus reservationVersion.

This endpoint moves a reservation in place with immutable before/after audit. The existing status-only RESCHEDULED transition remains unchanged and terminal; it does not move a reservation or automatically create another appointment. No lifecycle resurrection or administrator override is introduced.

## Enforcement entry-point review

Source search found appointment writes only in AppointmentService:

| Path | Enforcement |
| --- | --- |
| POST /api/appointments | Requires existing create permission; clinic/doctor locking, full availability validation, existing patient/department/chair validation, insertion and status history in one transaction |
| PUT /api/appointments/{id}/reservation | Existing edit permission, authorized exclusion, reviewed version, deterministic old/new doctor locks, full validation when scheduling fields change |
| PATCH /api/appointments/{id}/status | Existing permission-specific controller rules and lifecycle preserved; shared clinic lock before loading the appointment prevents stale status updates and leave-impact races |

There is no existing separate appointment import, ordinary edit, doctor-assignment or duration-update endpoint. New scheduling changes use the reservation API. The current lifecycle has no allowed transition from a nonblocking terminal state into a blocking state; regression tests ensure these transitions remain rejected. No additional availability check is imposed on existing blocking-to-blocking progression, completion or cancellation. Any future mutation path must join this lock/validation protocol before it can introduce a reservation.

## Error contracts

Availability enforcement errors use the existing JSON error convention with additional stable `code`: `{status,code,message,timestamp}`. No private scheduling detail or stack trace is included.

- 400: INVALID_DURATION, INVALID_SLOT_ALIGNMENT, INVALID_LOCAL_TIME; malformed availability/controller input uses INVALID_REQUEST. Invalid slot-setting values also return 400.
- 409: SCHEDULE_NOT_CONFIGURED, INACTIVE_DOCTOR, PAST_APPOINTMENT_TIME, CLINIC_CLOSED, DOCTOR_NOT_WORKING, DOCTOR_UNAVAILABLE, APPOINTMENT_OVERLAP, CHAIR_OVERLAP.
- INVALID_EXCLUSION: 404 for a missing/scoped-out record; 409 for an ineligible lifecycle/linked consultation. Doctor ownership denial is generic 404.
- 403: existing standardized authorization response. Scoped missing doctor/clinic is 404; missing platform clinic selection remains the existing 400 contract.
- 428/400/412: missing/malformed/stale quoted preconditions, using the existing EntryException response shape.

APPOINTMENT_OVERLAP communicates that the selected slot is no longer available. Clients should refresh and obtain renewed selection/review; neither server nor client should silently retry or substitute a time. Existing unrelated appointment validation errors retain their existing shapes.

## Permissions and isolation

| Operation | Required access |
| --- | --- |
| Availability | APPOINTMENT_VIEW and authorized active clinic |
| Creation | Existing APPOINTMENT_CREATE |
| Reservation update / availability exclusion | APPOINTMENT_EDIT; exclusion discovery additionally needs APPOINTMENT_VIEW |
| Slot settings read | ADMIN or SUPER_ADMIN plus CLINIC_SETTINGS_VIEW |
| Slot settings write | Same role/view requirements plus CLINIC_SETTINGS_MANAGE |

No new permissions or role grants. Doctors are scoped to their persisted doctor user identity unless also an authorized administrative role. Receptionist/attender scheduling access follows existing runtime appointment permissions; no private administrative configuration or leave permissions are required. Platform clinic context is explicit. New availability/reservation/settings APIs reject mismatched requested clinic context. Existing endpoints retain their existing resolver semantics while always reading/writing the effective clinic.

## Transactional locking and guarantees

All application appointment mutations acquire the clinic row lock before reading mutable appointment state. Schedule, closure, leave/preview and slot-setting writes use that same clinic-first protocol. Doctor profile edits/deactivation now also take clinic before doctor. Booking locks the assigned doctor; reassignment locks both doctor IDs in deterministic UUID order. Appointment changes occur after those locks. Status-only changes need the shared clinic lock and do not introduce new doctor assignments.

This serializes scheduling writes within one clinic, including different doctors. Different clinics have independent locks. It intentionally prioritizes consistency over same-clinic write throughput; availability reads remain nonlocking.

- Two overlapping bookings cannot both commit through the application APIs.
- Non-overlapping and different-doctor bookings can both succeed after serialization.
- Configuration/leave first: a subsequent booking reads the new state and rejects an invalid reservation.
- Booking/rescheduling/status change first: a subsequent leave mutation re-reads that committed appointment snapshot. A previously reviewed impact token is stale when the actionable appointment set or its time/status changes.
- Concurrent reservation edits with the same expected version cannot overwrite one another.
- Appointment mutation, trigger-maintained version/audit and existing status history roll back together.
- The Step 10J.3A in-place appointment update race is closed for all current application writers by the shared clinic lock. No automatic write retry occurs.

These are application transaction guarantees, not a database exclusion constraint covering arbitrary direct SQL. Privileged external writers must follow the protocol. No exclusion constraint is added that could invalidate historical overlaps. Existing assignment triggers remain in place. Existing consultation/Case Sheet lock ordering and lifecycle are not redesigned.

## Migration V34

`V34__appointment_availability.sql` adds:

- Versioned clinic_slot_configuration with allowed interval constraint, existing immutable clinic configuration audit integration, and delete/truncate protection.
- Appointment reservation_version, initial 0; a trigger increments it on doctor/date/time/status changes and appends before/after appointment_reservation_audit. Audit update/delete/truncate is blocked.
- A clinic/doctor/date/start/end partial index matching existing blocking status semantics.

No existing appointment interval, status, estimate, clinical record, role grant or historical audit row is rewritten. The new version column supplies an initial review token, not fabricated history. V33 and earlier migrations are unchanged. V34 was applied only to the isolated verification database. Normal production migration planning must account for ALTER TABLE/index locks; no shared/production migration or deployment occurred.

## Legacy compatibility and limits

Existing reservations outside hours or overlapping subsequently acknowledged leave/closures are retained. Authorized clinical progression and cancellation do not require them to satisfy new availability. Existing estimate mismatches remain valid. A requested new/changed reservation must satisfy current configuration; unconfigured clinics can no longer create new bookings.

The old V4 doctor_schedule/break/availability_exception tables have no active Java configuration workflow. V32 weekly configuration and V33 leave are authoritative for this engine. Legacy rows are not migrated, deleted, merged or interpreted as overrides. Installations using direct legacy-table integrations need an explicit data review before rollout; this task did not inspect shared/production data. No 24-hour or legacy opening-hours fallback exists.

Clinic-wide serialization is a throughput limitation. Slots currently represent doctor availability, not chair selection; actual creation/rescheduling still checks the selected existing chair. No overnight or cross-DST-transition booking, monthly aggregation, chair availability discovery, automatic conflict resolution or appointment cancellation is added.

## Changed files

- `src/main/java/com/dentalclinic/appointment/availability/AvailabilityContracts.java`
- `src/main/java/com/dentalclinic/appointment/availability/AvailabilityException.java`
- `src/main/java/com/dentalclinic/appointment/availability/AvailabilityIntervals.java`
- `src/main/java/com/dentalclinic/appointment/availability/AppointmentAvailabilityService.java`
- `src/main/java/com/dentalclinic/appointment/availability/AppointmentAvailabilityController.java`
- `src/main/java/com/dentalclinic/appointment/service/AppointmentService.java`
- `src/main/java/com/dentalclinic/appointment/entity/Appointment.java`
- `src/main/java/com/dentalclinic/appointment/dto/AppointmentResponse.java`
- `src/main/java/com/dentalclinic/common/exception/GlobalExceptionHandler.java`
- `src/main/java/com/dentalclinic/doctor/service/DoctorManagementService.java`
- `src/main/resources/db/migration/V34__appointment_availability.sql`
- `src/test/java/com/dentalclinic/appointment/AvailabilityIntervalsTest.java`
- `src/test/java/com/dentalclinic/consultation/AppointmentAvailabilityDatabaseTest.java`
- This report.

Pre-existing untracked Step 10J.3A implementation/report/test files are preserved. Frontend files are untouched.

## Verification

Verification uses only `dental_clinic_v18_verification_10h2_10j2a`, with build output under `target/10j4a-verification`. The existing main JAR remains SHA-256 `3BDABD2056E4C08E38A7B015B7BEE45A193A52EF4D93EC55E6C5E0DAC803AB12`.

- Initial focused verification: 63 passed, no failures/skips.
- Full regression/package run: **756 discovered, 614 passed, 142 opt-in skipped, zero failures/errors**. Command selected `-Dtest=*,!OdontogramArchiveDatabaseTest package` with the isolated lifecycle database enabled.
- Six additional concurrency/compatibility tests were then added. Final focused/package run: **80 passed, zero failures/errors/skips** (75 AppointmentAvailabilityDatabaseTest, including 30 inherited clinical lifecycle regressions; 5 interval unit tests).
- Latest per-class Surefire reports across these runs: **762 discovered, 620 passed, 142 skipped, zero failures/errors**. This is a consolidated result, not an additional full-suite run; repeat executions are not added together.
- Relevant passing classes include DoctorUnavailabilityDatabaseTest 69, DoctorScheduleDatabaseTest 54, ClinicScheduleDatabaseTest 48, DoctorManagementDatabaseTest 58, ConsultationLifecycleDatabaseTest 30, PerformedProcedureDatabaseTest 53, TreatmentDecisionDatabaseTest 49 and AppointmentLookupServiceTest 5. Inherited tests are included in class totals, not claimed as distinct feature tests.
- Skipped opt-in tests: OTP security 7, Web sessions 13, Case Sheet entries 17 plus migration 1, clinic integration 4, clinical visits 11, consultation discovery 12, Odontogram configuration 10 plus mutation 20, Treatment Plan items 46 plus migration 1.
- **One class explicitly excluded:** OdontogramArchiveDatabaseTest, requiring a different isolated database fixture. It contains 14 declared tests plus 20 inherited tests; these are outside the 142 reported skips and were not executed.
- Executable packaging passed. Manifest verified Spring Boot JarLauncher and DentalClinicApiApplication. Artifact: `target/10j4a-verification/dental-clinic-api-0.0.1-SNAPSHOT.jar`.
- Logs: temporary-directory `availability-focused.log`, `availability-final.log`, `availability-final-focused.log`; XML reports: `target/10j4a-verification/surefire-reports`. The temporary build POM changed only output location and was removed after verification.
- Final tracked/new-file whitespace checks passed. No frontend tests were needed or run for this backend-only change. No browser/device verification is claimed.

The final focused run printed an OpenJDK class-sharing warning through PowerShell's NativeCommandError formatting. Maven reported BUILD SUCCESS and Surefire reported zero errors; this was not a test failure.

## Step 10J.4B integration requirements

1. Query availability with actual intended booking duration. Do not use estimated duration to silently rewrite start/end times.
2. Use returned timezone, interval, configured state, reasons and slots. Do not assume weekdays, opening times or a fixed 15-minute interval.
3. Preserve selected patient/doctor/clinic context. Discard stale results when any context/date/duration changes.
4. Submit start/end times exactly; creation independently revalidates. On structured 409 conflict, refresh and require selection/review rather than automatically choosing another slot.
5. For rescheduling, use the authorized exclusion and the exact reservationVersion as quoted If-Match. A 412 requires authoritative reload and renewed review. Never automatically repeat an uncertain mutation.
6. Existing booking UI may now receive schedule-not-configured, inactive, out-of-hours, alignment, closure, leave or past-time errors. This is an intentional backend enforcement change; the booking UI was not redesigned here.
7. Configure slot interval through administrative settings only. Appointment users receive its effective value in availability without broader administrative access.

## Manual backend acceptance checklist

- In an authorized development environment, configure seven explicit days and query both weekday and weekend slots; verify breaks and non-15-minute durations.
- Create adjacent bookings, then attempt overlapping, misaligned and out-of-hours requests; verify structured errors and no unintended insert.
- Change hours, closure, leave and slot interval in a second session while booking/rescheduling; verify current-state validation and stale impact rejection.
- Reschedule with current/stale/missing versions; verify preserved estimate, patient, status and audit.
- Verify receptionist/attender appointment access without Clinic Settings/leave access, doctor own scope, cross-clinic denial and explicit platform clinic requirements.
- Confirm legacy check-in/consultation/completion/cancellation still works after configuration changes.

No manual production/API deployment verification is claimed. Stop after Step 10J.4A; no frontend redesign or billing work.
