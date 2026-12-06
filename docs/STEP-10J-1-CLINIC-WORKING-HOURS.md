# Step 10J.1 — Clinic Working Hours and Holidays

## Architecture findings before implementation

Inspected existing ClinicSettings/ClinicService, V4 appointment schema, AppointmentRepository, runtime capabilities and management navigation. ClinicSettings stores general preferences and an extensible settings_json, but has no working-hours contract. V4 doctor_schedule and doctor_schedule_break are doctor-specific and are not substitutes for clinic operating hours. No clinic holiday implementation exists. Appointment overlap checks currently use clinic, doctor/chair, date, status and time; this step will not change them. Latest migration is V27.

Existing CLINIC_SETTINGS_MANAGE will authorize management. Read-only schedule access will accept that permission or APPOINTMENT_VIEW; no grants or roles change. Effective clinic is resolved and explicitly checked against requested clinic. The existing Manage navigation has no implemented Clinic Settings page, so one clinic configuration page will be added there.

## Design

V28 will add a versioned complete weekly schedule, dated closures and append-only configuration audit. Missing weekly row means unconfigured (not closed or 24-hour operation). All seven days require explicit open/closed choices; sessions use clinic-local times and no overnight intervals. Weekly writes are atomic. Date-specific closures are independent and support full/partial days, non-overlap, versioned edits and audited removal for future dates only. Clinic row locking serializes first creation and overlap checks. No defaults or holidays are seeded. Existing appointment records and booking behavior remain untouched.

Implementation and validation results follow below.

## Implemented configuration model

No weekday or weekend is predefined. All seven weekday names are identifiers only. No clinic receives rows, sessions, open/closed choices or holidays automatically. A missing weekly row returns configured=false, version=0, days=[]. First save requires seven distinct, explicitly selected days. A saved closed day has no sessions; an open day has one or more. There is no two-session limit. Adjacent sessions are allowed, overlapping/duplicate sessions are rejected, and sessions are sorted chronologically. Time precision is minutes; overnight sessions are unsupported.

Weekly configuration is stored as one validated JSONB aggregate with version/actor/timestamps, so partial weekly persistence is impossible. Date-specific closures have independent rows and versions. Full-day and partial-day closures may be recorded on normally open or closed days. Conflicting entries on the same date are rejected; adjacent partial closures are allowed. Only dates strictly after the clinic-local current date can be created, edited or removed. Past and same-day entries are read-only in this phase. Removal is a retained tombstone, not physical deletion.

V28__clinic_operating_configuration.sql adds clinic_weekly_schedule, clinic_closure, clinic_schedule_audit, foreign keys, constraints, date lookup index and atomic audit triggers. Immutable audit snapshots retain the complete prior/new values, actor and server timestamp; the clinic closure name/reason is included in those snapshots. Nothing is seeded, and no earlier migration is modified. V28 was applied only to the isolated verification database dental_clinic_v18_verification_10h2_20261110. No shared/production database was changed.

## API contract

Base: /api/clinics/{clinicId}/operating-configuration

- GET /weekly: {clinicId, timezone, configured, version, days}. This also provides configuration status.
- PUT /weekly: {days:[{day:"MONDAY",open:true,sessions:[{start:"09:00",end:"12:00"}]}...]} with all seven explicitly configured days. The example interval is illustrative, never a default.
- GET /closures?page=0&size=20&from=YYYY-MM-DD&to=YYYY-MM-DD: {content,page,size,totalElements,totalPages}. Both filters optional/inclusive; size maximum 100. Stable order date ASC, id ASC.
- GET /closures/{id}: authoritative closure, including removed state for uncertain-outcome reconciliation.
- POST /closures: {id,date,name,fullDay,start,end}. Stable client-generated UUID prevents duplicate creation. Returns 201 with saved closure.
- PUT /closures/{id}: same editable fields, response is saved closure.
- POST /closures/{id}/remove: no body; returns retained removed closure.

Closure response: id, clinicId, date, name, fullDay, start, end, version, removed. Created/updated actor/timestamps and before/after snapshots are persisted in the database, not exposed as a new history UI.

All saved mutations require quoted If-Match. Weekly first creation uses "0"; saved schedules and closures start at version 1. Missing precondition: 428; malformed: 400; stale: 412; invalid fields: 400; overlapping/past/removed/duplicate creation: 409. Unauthorized requests use existing authentication/authorization handling; wrong clinic or missing closure returns 404. No authentication/CSRF changes.

Effective clinic resolution is followed by an explicit requested-ID match. Clinic row locking serializes first-time creation, weekly saves and closure overlap/version checks. These configuration-only writers do not acquire appointment/clinical locks or modify existing appointments. Audit is committed atomically with every successful mutation.

## Permissions and navigation

Read endpoints accept CLINIC_SETTINGS_MANAGE or APPOINTMENT_VIEW. Mutations require CLINIC_SETTINGS_MANAGE exclusively. No role bypass or new permission/grant was introduced. Thus authorized doctors/receptionists and other appointment readers may see schedules, but appointment scheduling capability never grants management. ATTENDER receives no management access.

Manage → Clinic Settings opens the shared responsive Working Hours and Holidays & Closures screen. This is the first implemented settings page, not a parallel replacement for an existing settings module. Existing generic backend clinic settings contracts are unchanged.

First-time UI leaves all days and times blank. Administrators may add/remove arbitrary sessions, explicitly close days (confirming removal of unsaved sessions), copy from a configured day to selected destinations or to all seven days, save or confirm discarding changes. Read-only users see saved values. Time selection uses a dependency-free inline hour/minute picker with Cancel/Use time; it does not require manual HH:mm entry. The shared calendar picker handles closure dates and list filters. A single internal closure form avoids stacked dialogs.

The list is server-paginated, with compact rows/cards and formatted dates. Only future closure rows expose editing. Closure removal requires explicit confirmation. No raw identifiers are primary labels. Refresh/retry of the closure list is independent of unsaved weekly edits.

Account, request-context and clinic changes remount the editor; unmount guards prevent late reads/writes from changing its state. Duplicate submission is blocked synchronously. Network/malformed outcomes block further writes and offer Check latest state, which only reads. Authoritative equality/version checks are required before success; otherwise reload and renewed review are required. No automatic write retries. Recoverable validation errors retain form data. Navigation and browser unload use existing unsaved-change protection patterns.

## Files changed for Step 10J.1

Backend:
- docs/STEP-10J-1-CLINIC-WORKING-HOURS.md
- src/main/resources/db/migration/V28__clinic_operating_configuration.sql
- src/main/java/com/dentalclinic/clinic/scheduling/ScheduleContracts.java
- src/main/java/com/dentalclinic/clinic/scheduling/ScheduleValidation.java
- src/main/java/com/dentalclinic/clinic/scheduling/ClinicScheduleService.java
- src/main/java/com/dentalclinic/clinic/scheduling/ClinicScheduleController.java
- src/test/java/com/dentalclinic/consultation/ClinicScheduleDatabaseTest.java

Frontend:
- app/(app)/(main)/clinic-settings.tsx (existing Expo Router root retained)
- src/features/clinic-schedule/ClinicScheduleScreen.tsx
- src/features/clinic-schedule/TimeField.tsx
- src/features/clinic-schedule/schedule.ts
- src/lib/auth/capabilities.ts
- src/navigation/app-navigation.ts
- src/navigation/route-access.ts
- src/navigation/shell-presentation.ts
- tests/clinic-schedule.test.ts
- tests/authorization.test.ts
- tests/navigation.test.ts
- tests/platform-navigation.test.ts

Pre-existing Step 10I changes were preserved and are not Step 10J.1 edits.

## Scenario coverage

| Scenario | Supported | Automated coverage |
| --- | --- | --- |
| Sunday working | Yes | Backend and frontend |
| Saturday working | Yes | Backend and frontend |
| Monday/arbitrary weekday closure | Yes | Backend and frontend |
| Seven-day operation | Yes | Backend and frontend |
| Multiple daily sessions, including more than two | Yes | Backend and frontend |
| No configured hours, no defaults | Yes | Backend and frontend |
| Independent date-specific holidays | Yes | Backend; frontend API/validation tests |
| Holiday on a working Sunday or closed weekday | Yes | Backend |
| Concurrent first saves and overlapping closures | Yes | PostgreSQL concurrency tests |
| Existing appointment data preserved | Yes | PostgreSQL before/after comparison and regression suites |

## Verification and limitations

Broad backend suite: 495 discovered, 371 passed, 124 opt-in skipped, zero failures/errors. Existing OdontogramArchiveDatabaseTest exclusion retained because it requires separate database configuration; it is not claimed verified here. Initial focused run: 95 passed (42 schedule-class tests including 30 inherited lifecycle tests, plus 53 Performed Procedures tests). Final schedule-only rerun: 43 passed, zero failures/errors/skips (13 schedule tests plus 30 inherited lifecycle tests), including the explicit Sunday/clinic-local-date test. Counts overlap and must not be added as unique tests.

Full frontend suite initially found eight expected navigation/capability assertion failures from the new entry. Assertions were updated to the explicit new permission contract; no runtime permission restrictions were relaxed. Final full frontend suite: 1,520 passed, zero failed/skipped. After isolating closure-list refresh from unsaved weekly edits, the final 25 focused tests, TypeScript and Web export passed again. Schedule-specific tests cover data validation, copy behavior, API parameters, timezone boundaries and source-level UI safeguards. They are not rendered-device interaction tests.

TypeScript and Expo Web export passed. Backend verify/package passed into target/10j-package using a temporary POM; the original target/dental-clinic-api-0.0.1-SNAPSHOT.jar hash remained unchanged. Lint was attempted but package.json has no lint script. No dependency was installed to work around that. Final diff/whitespace checks passed in both repositories, including new files.

No overnight sessions, same-day exceptional changes, native OS time-picker chrome, schedule effective-date history selection, configuration history UI, doctor schedules or availability calculation are implemented. Audit history is retained. UI network/account protections have code-level tests but still require the manual end-to-end checks below. No manual browser/iPhone/Android verification is claimed.

## Manual Web / iPhone / Android checklist

1. Select a clinic with no saved hours. Confirm all seven days say unconfigured and no sessions or holidays are invented. Save must require explicit choices for every day.
2. Configure Sunday and Saturday as working, Monday and another weekday closed, and a day with three sessions. Try adjacent, overlapping and overnight ranges; confirm validation and no partial save.
3. Copy Sunday to explicitly selected days, then to all seven. Verify no persistence until Save; cancel/discard and browser/native Back must warn before losing changes.
4. Reload the saved schedule. Verify a read-only appointment user can inspect it but cannot manage it. Test another clinic with a different week.
5. Add a full-day future closure and partial closures on an open Sunday and closed weekday. Check date filters, pagination, editing, removal confirmation and overlapping-entry rejection. Existing appointments must remain unchanged.
6. Edit the same schedule/closure in two tabs. Verify the stale tab cannot overwrite the winner and must reload/review. Double-click Save and simulate a lost response; Check latest state must issue reads only, never repeat the write.
7. Switch clinic, log out or change accounts while requests are pending. Verify no prior-clinic data or unsaved edits appear in the new context.
8. On narrow iPhone/Android widths, check wrapping, touch targets, calendar dismissal, hour/minute selection, keyboard access, scrolling, closure form cancellation and navigation warnings. On desktop, verify compact alignment and keyboard focus.

## Future integration

Step 10J.2 should reuse existing doctor_schedule/break infrastructure after its own assessment, not overload this clinic model. Step 10J.3 should intersect clinic-local weekly sessions with dated closure exclusions, doctor sessions/breaks/leave, existing conflicts and requested duration. Unconfigured must remain distinct from closed and open; the future engine must define its explicit configuration-required response. Existing appointments outside a newly configured schedule must be preserved and surfaced as exceptions for authorized human review, never automatically cancelled, moved or retroactively invalidated. No such engine or booking change is included here.
