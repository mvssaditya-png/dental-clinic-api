# Step 10J.2A — Doctors Management

Automated verification complete; manual visual/device acceptance pending. Verified/resumed: 7 December 2026. Scope: approved single-clinic doctor management. Multi-clinic identity and membership redesign is deferred.

## Implementation and identity model

The module reuses AppUser, DoctorProfile, existing DOCTOR role provisioning and existing appointment/clinical foreign keys. AppUser and DoctorProfile remain bound to one clinic; UNIQUE(doctor_profile.user_id) remains authoritative. No duplicate identity system, membership tables, credentials, passwords or authentication flow were introduced.

Provisioning uses the existing POST /api/doctors endpoint and USER_CREATE permission. OTP and provisioning both accept exactly ten digits matching `^[6-9][0-9]{9}$`. OTP performs exact phone lookup; country prefixes, spaces and punctuation are not normalized away. The new UI and service reject those alternate formats rather than introduce a competing normalization rule.

A phone reservation row is locked before inspecting accounts. Eligible reuse requires exactly one matching account, the same clinic, ACTIVE account status, an already assigned DOCTOR role and no existing professional profile. Reuse preserves names, phone/email, account status and all existing roles/permissions. Existing non-doctor accounts, inactive accounts, existing profiles, multiple matches and cross-clinic identities receive the same generic provisioning conflict. No account is moved, reactivated, merged or elevated. New identities retain the established authorized provisioning behavior: ACTIVE unverified account, DOCTOR role, OTP authentication; no password is generated. Entered account details do not overwrite a reused account.

On 6 December, aggregate-only read inspection of the intended local development database found **0 duplicate non-null phone groups and 0 noncanonical phone values**. This is a local snapshot, not a claim about other installations. Existing duplicates elsewhere are neither merged nor modified. They remain a login risk because OTP rejects multiple active matches. Operators must assess those installations separately; this step performs no destructive remediation.

## API contracts

Existing POST /api/doctors and GET /api/doctors, GET /api/doctors/{id} remain. Create uses existing request/response shape and returns 201. Account/profile uniqueness races now produce generic 409 conflicts. Experience is bounded to 0–100 and bio to 2,000 characters.

New management endpoints:

- `GET /api/doctors/management?clinicId=...&search=...&active=...&page=0&size=20`
- `GET /api/doctors/management/{id}?clinicId=...`
- `PUT /api/doctors/management/{id}?clinicId=...`
- `PATCH /api/doctors/management/{id}/status?clinicId=...`

Discovery returns `{content,page,size,totalElements,totalPages}` with size 1–100, default 20. Search is bounded to 100 characters and matches name, specialization and registration number; SQL wildcard characters are escaped. Active is optional; omitting it includes both statuses. Sort is lower(first name), lower(last name), ID. Results/counts are clinic-scoped joined queries, with no N+1 user lookup. Specialization is a free-text model field and participates in the common search; no controlled specialization catalogue was invented.

Management rows include id, clinicId, userId, names, specialization, registrationNumber, qualification, designation, experienceYears, bio, active, version and authorized phone/email. Contact values are null for directory-only access to another doctor. Full users, credentials and authentication secrets are never returned.

PUT updates only professional fields: specialization, registrationNumber, qualification, designation, experienceYears and bio. Account names, phone/email, roles, clinic and identity remain unchanged. PATCH takes `{active: boolean, reason?: string}`; deactivation requires a nonblank reason of at most 500 characters. Missing active now returns 400 rather than silently defaulting to false.

Both updates require quoted If-Match: missing 428, malformed 400, stale 412. Status conflicts and deactivation blockers return 409. Clinic mismatch/missing profile returns 404. UI never automatically repeats a write following an uncertain outcome; it requires read-only reload/review. Confirmed updates are followed by an authoritative detail read.

## Permissions and isolation

Seeded doctor-management policy (effective runtime permissions remain authoritative):

| Role | Directory/profile | Create | Edit/status | Contact information |
| --- | --- | --- | --- | --- |
| SUPER_ADMIN | Selected authorized active clinic | USER_CREATE | USER_EDIT | USER_VIEW |
| ADMIN | Bound active clinic | USER_CREATE | USER_EDIT | USER_VIEW |
| DOCTOR | Own profile only via DOCTOR_SELF_VIEW | No | No | Own values only |
| RECEPTIONIST | Safe directory via DOCTOR_DIRECTORY_VIEW | No | No | Other doctors' contact values omitted |
| ATTENDER | No new management access | No | No | No |

V29 adds DOCTOR_DIRECTORY_VIEW for SUPER_ADMIN/ADMIN/RECEPTIONIST and DOCTOR_SELF_VIEW for DOCTOR. Existing USER_VIEW/USER_CREATE/USER_EDIT grants are reused for administrative operations. No frontend role-name bypass exists. Backend method authorization guards the endpoints, own-profile queries restrict user ID, and clinic resolution validates requested scope. Platform users need explicit clinic context. Existing booking-doctor selection API remains separate from contact/profile management permissions.

## Deactivation and concurrency

Deactivation retains account login status, all existing appointments and clinical references. It does not cancel/reassign anything. It is blocked by unresolved appointments on or after clinic-local today, CHECKED_IN/WAITING/IN_CONSULTATION appointments regardless of date, and STARTED/IN_PROGRESS consultations. Reactivation requires the account still to be ACTIVE. No hard-delete API is added.

Profile version checks execute under the doctor row lock. New appointment assignment and consultation insertion use a database trigger to lock the same doctor row and validate active clinic ownership. A successful clinical start/booking causes subsequent deactivation to see the new blocker; deactivation first prevents the new assignment/start. Deactivation reads dependent rows without locking them, avoiding a reverse child-row locking dependency. Existing clinical lock protocols are not replaced.

Verification also changed omitted status values from implicit deactivation to an explicit 400 and made provisioning constraint failures generic 409 responses.

A verification defect was found in V29: Hibernate may include unchanged doctor_id in UPDATE statements. V30 preserves such updates so historical appointment changes are not blocked merely because their doctor is inactive. Changed assignments and new consultations still require an active doctor.

Phone creation locks a reservation row shared with the app_user insertion trigger. Concurrent creation/reuse cannot create a second account/profile. Unique doctor/user and registration constraints remain. Database-trigger rejection of a racing new booking is authoritative; booking UI still uses its existing error/recovery conventions.

## Migrations

- **V29__doctor_management.sql**: adds profile version (initial 0), immutable doctor_management_audit, phone identity reservation table seeded with distinct existing values, duplicate-prevention trigger, two limited read permissions/grants, and assignment/start guards. No account identity or existing clinical history is rewritten.
- **V30__doctor_assignment_guard_updates.sql**: additive correction to allow unchanged doctor/clinic references during appointment updates. V29 and earlier migrations were not edited during the resumed verification.
- Audit records creation, professional changes and activation/deactivation atomically, with doctor, clinic, actor, server timestamp, before/after profile and reason where applicable. Update/delete/truncate protections preserve audit history.
- Both migration testing and all concurrency writes use only `dental_clinic_v18_verification_10h2_10j2a`. No shared/production migrations were applied.

## Frontend and navigation

Manage → Doctors now opens `/doctors`, with `/doctors/new`, `/doctors/[id]`, `/doctors/[id]/edit`. `/users` remains preserved with its original USER_VIEW requirement; the new doctor-directory/own-profile grants do not widen legacy Users access. Desktop and mobile navigation reuse existing capability filtering. The list has server-side search/status/pagination, bordered filters, compact table/mobile cards, status chips, View and Add actions. Route parameters preserve search/status/page through detail/edit/back navigation. Details show professional fields, permitted contacts, status and clinic context; no unavailable schedule tabs are exposed.

Forms share validation/payload helpers, use a sticky safe-area footer, prevent duplicate submissions and preserve recoverable drafts. Version conflicts/uncertain responses block further writes until renewed review. Deactivation requires confirmation and reason. Identity/request/clinic keys remount state; effects abort and suppress late reads. Unsaved route/back/unload safeguards remain. No storage of private doctor data was introduced.

## Files in Step 10J.2A

Backend:
- `.pom-10j2a.xml` (separate verification build output; already present on resume)
- `src/main/java/com/dentalclinic/doctor/dto/CreateDoctorRequest.java`
- `src/main/java/com/dentalclinic/doctor/service/DoctorService.java`
- `src/main/java/com/dentalclinic/doctor/service/DoctorManagementService.java`
- `src/main/java/com/dentalclinic/doctor/controller/DoctorManagementController.java`
- `src/main/resources/db/migration/V29__doctor_management.sql`
- `src/main/resources/db/migration/V30__doctor_assignment_guard_updates.sql`
- `src/test/java/com/dentalclinic/consultation/DoctorManagementDatabaseTest.java`
- `docs/STEP-10J-2A-DOCTORS-MANAGEMENT.md`

Frontend:
- `app/(app)/(main)/doctors/index.tsx`
- `app/(app)/(main)/doctors/new.tsx`
- `app/(app)/(main)/doctors/[id]/index.tsx`
- `app/(app)/(main)/doctors/[id]/edit.tsx`
- `src/features/doctors/DoctorsScreen.tsx`
- `src/features/doctors/doctors.ts`
- `src/lib/auth/authorization.ts`
- `src/lib/auth/capabilities.ts`
- `src/navigation/app-navigation.ts`
- `src/navigation/route-access.ts`
- `src/navigation/shell-presentation.ts`
- `tests/authorization.test.ts`
- `tests/doctors.test.ts`
- `tests/platform-navigation.test.ts`
- `tests/route-access.test.ts`

Earlier Clinic Settings, performed-procedure and other unrelated changes were preserved. Most implementation was already committed at resume; this session only fixed verification findings, extended tests and completed documentation.

## Verification results

- Final focused PostgreSQL run: **156 passed, 0 failed, 0 skipped** (58 DoctorManagementDatabaseTest, 53 PerformedProcedureDatabaseTest, 45 ClinicScheduleDatabaseTest; inherited lifecycle tests are included in these invocation counts).
- Final broader backend suite: **556 discovered: 414 passed, 142 opt-in skipped, 0 failures/errors**. Command excludes OdontogramArchiveDatabaseTest because its fixture requires a differently named dedicated database; that exclusion is additional to the 142 reported skips. Do not sum focused and broad totals: they overlap.
- Separate-output backend package: passed at `target/10j2a-verification/dental-clinic-api-0.0.1-SNAPSHOT.jar`. Spring Boot repackage produced an executable artifact.
- Diff/whitespace checks: passed. No running JAR replacement.

- Focused frontend/navigation/permission tests: **129 passed, 0 failed, 0 skipped**.
- Full frontend suite: **1,552 passed, 0 failed, 0 skipped**.
- Skipped opt-in database/migration tests: OTP security 7; Web sessions 13; Case Sheet entries 17 + migration 1; clinic integration 4; clinical visits 11; consultation discovery 12; Odontogram configuration 10 and mutation 20; treatment-plan items 46 + migration 1. Total 142. These suites require separate enabling/fixture configuration.
- TypeScript --noEmit: passed.
- Expo Web export: passed, `%TEMP%/dental-10j2a-final-export`.
- Lint: not run; package.json has no configured lint script.
- Browser inventory attempted: browser access host unavailable. No rendered browser screenshots or physical device testing claimed; visual acceptance remains pending.
- Logs: `%TEMP%/10j2a-v30-focused.log`, `10j2a-final-package.log`, `10j2a-final-front-focused.log`, `10j2a-final-front-full.log`, `10j2a-final-export.log`.
- Existing target JAR hashes match the previously recorded values: main `3BDABD2056E4C08E38A7B015B7BEE45A193A52EF4D93EC55E6C5E0DAC803AB12`; target/10j-package `A76F7D2A2389F2690FE60FF85D94006F2BCDAB48027FF225CC6A9A4F26B48663`.

Tests cover duplicate/OTP-format identity rejection, concurrent creation/reuse, no role escalation or account reactivation, privacy and clinic scope, deterministic pagination, version preconditions, missing status rejection, audit rollback/immutability, booking and consultation-start races in both orders, historical reference retention and inactive booking exclusion. Frontend tests include pure adapter/validation assertions and source contracts; they are not rendered interaction tests.

## Read-only Clinic Settings permission inspection

This is a finding only; no Clinic Settings permissions or behavior were changed.

`clinicSchedule.view` accepts CLINIC_SETTINGS_MANAGE **or APPOINTMENT_VIEW**. The navigation item and `/clinic-settings` route both use it. ClinicScheduleController also accepts either permission for reads; mutation methods require CLINIC_SETTINGS_MANAGE.

| Seeded role | Navigation/direct settings page | Backend reads | Backend mutations |
| --- | --- | --- | --- |
| SUPER_ADMIN | Yes, selected active clinic | Yes | Yes |
| ADMIN | Yes, bound active clinic | Yes | Yes |
| DOCTOR | **Yes** via APPOINTMENT_VIEW | **Yes** | No |
| RECEPTIONIST | **Yes** via APPOINTMENT_VIEW | **Yes** | No |
| ATTENDER | **Yes** via APPOINTMENT_VIEW | **Yes** | No |

Read-only queries against the fully migrated isolated verification database confirmed this grant matrix. All five seeded roles have APPOINTMENT_VIEW; the three nonadmin roles do not have CLINIC_SETTINGS_MANAGE by these grants. Custom runtime grants can change effective access; this is not a claim that role names bypass permissions.

**Discrepancy:** the three nonadmin roles can access the administrative settings page and read configuration, contrary to the requested admin-only page policy. A future separate change should gate the administrative navigation/route by CLINIC_SETTINGS_MANAGE and explicitly decide whether operational schedule-read endpoints should remain available for scheduling. Do not conflate page access with future availability-engine read needs.

## Local startup and operational notes

No deployment or backend restart was performed. After independently confirming the intended local database, an operator may start the separate executable artifact with the established script:

```powershell
$env:JAVA_HOME = 'C:\Users\Aditya Malla\.jdks\ms-17.0.18'
.\scripts\Start-LocalWeb.ps1 -LocalOtpConsole -JarPath 'target/10j2a-verification/dental-clinic-api-0.0.1-SNAPSHOT.jar'
```

Stop the existing backend in its own IDE/terminal first. Normal startup applies pending Flyway migrations to that configured local database; do not point it at shared/production data. Keep OTP entry local to the login page. Refresh/re-authenticate to obtain new runtime read permissions. Existing native JWT/SecureStore and web cookie/CSRF behavior remain unchanged. The main running artifact was not replaced.

## Manual acceptance checklist (pending)

1. Desktop/tablet and 320/375/390px: list/table/cards, filter alignment, status chips, pagination and no horizontal overflow.
2. Search name/specialization/registration, literal `%`/`_`, All/Active/Inactive, clear, empty/error/Retry. Return from detail with the same filters/page.
3. Add new doctor; reuse an eligible same-clinic doctor account. Verify generic conflicts for existing profile, non-doctor, inactive and conflicting identity. No role/status/contact changes on reuse.
4. Add/Edit validation, arbitrary optional fields, duplicate clicks, unsaved Cancel/back, keyboard/safe-area footer on iPhone/Android. Edit must leave account identity and login unchanged.
5. Admin versus own-doctor/receptionist/attender access, direct URLs, contact privacy, platform clinic selection and clinic/account switch during requests.
6. Stale If-Match and uncertain save: no automatic resubmit; reload/review before another write.
7. Deactivation reason/confirmation, clear blockers for future appointments and active visits; no cancellations/reassignments. Confirm inactive doctor absent from new booking selection while history remains readable.
8. Capture desktop/mobile list, Add/Edit/detail, validation and deactivation dialog screenshots for visual acceptance.

## Limitations

Single-clinic identity only; multi-clinic membership, transfers, merging and self-editing are deferred. Account name/contact changes and account activation are not part of professional profile editing. Legacy duplicates elsewhere require separate reviewed remediation. Some opt-in suites require different fixtures and were not enabled. Browser/device visual acceptance remains pending. No Doctor Working Hours, Leaves, availability engine, scheduling redesign, Billing, Invoices or Payments work was started.
