# Step 10J.2A.1 � Clinic Settings permissions

## Policy and compatibility
Administrative Clinic Settings now requires an ADMIN or SUPER_ADMIN runtime role **and** CLINIC_SETTINGS_VIEW. Writes additionally require CLINIC_SETTINGS_MANAGE. Roles alone never grant access. A user with an administrative role and view-only permission can read but cannot mutate. DOCTOR, RECEPTIONIST and ATTENDER cannot access these APIs even if mistakenly given settings permissions. Existing clinic resolution, active-clinic checks and cross-clinic 404 handling are unchanged.

APPOINTMENT_VIEW and all appointment endpoints remain unchanged. Future availability APIs must define their own scheduling authorization rather than reuse administrative settings endpoints.

## Migration
V31__clinic_settings_permissions.sql adds CLINIC_SETTINGS_VIEW, grants VIEW and existing MANAGE to ADMIN/SUPER_ADMIN, and removes settings grants from non-administrative roles. It does not modify appointments, weekly schedules, closures, configuration audit rows or earlier migrations. Applied only to dental_clinic_v18_verification_10h2_10j2a for verification. Shared/production databases were not migrated.

## API enforcement
All routes under /api/clinics/{clinicId}/operating-configuration:
- GET /weekly, /closures, /closures/{id}: administrative role + VIEW.
- PUT /weekly, POST /closures, PUT /closures/{id}, POST /closures/{id}/remove: administrative role + VIEW + MANAGE.
- Unauthorized authenticated requests return 403 through existing standardized handling.
- No public configuration-audit read endpoint exists; immutable persistence is unchanged.
- No request/response DTO, version precondition, concurrency or closure policy changes.

Existing scheduling users lose administrative read access intentionally. Administrators must refresh their authentication snapshot after the updated backend and migration are activated so the new VIEW authority is recognized.

## Frontend
The existing shared capability mapping drives desktop sidebar, mobile More, direct /clinic-settings routing and screen access. It now applies the same role + permission contract. Mutation controls retain the manage capability check. Permission changes are added to the editor identity reset, alongside account/request/clinic changes, discarding inaccessible retained state and invalidating pending responses. Existing 403 feedback is retained. No UI redesign.

## Files for this step
Backend:
- src/main/java/com/dentalclinic/clinic/scheduling/ClinicScheduleController.java
- src/main/resources/db/migration/V31__clinic_settings_permissions.sql
- src/test/java/com/dentalclinic/consultation/ClinicScheduleDatabaseTest.java
- docs/STEP-10J-2A-1-CLINIC-SETTINGS-PERMISSIONS.md

Frontend:
- src/lib/auth/authorization.ts
- src/lib/auth/capabilities.ts
- src/features/clinic-schedule/ClinicScheduleScreen.tsx
- tests/authorization.test.ts
- tests/navigation.test.ts
- tests/platform-navigation.test.ts
- tests/clinic-settings-permissions.test.ts

Unrelated existing doctor, route and V30 changes are preserved.

## Verification
- PostgreSQL ClinicScheduleDatabaseTest: 48 passed, 0 failed, 0 skipped (includes inherited clinical lifecycle regression tests).
- HTTP read/write forbidden responses, all five roles including mistakenly assigned settings authorities, seeded grant matrix, appointment grants, cross-clinic rejection, view-only administration and missing view permission tested.
- Existing weekly validation, seven-day schedules, closure overlap, audit immutability, rollback and version/concurrency tests passed.
- TypeScript: passed.
- Web export: passed, temporary settings-permissions-export output.
- Frontend suite: 1,559 passed, 0 failed, 0 skipped. Initial run identified obsolete appointment-based menu expectations; these were corrected and the full suite rerun successfully.
- Separate-output Maven package: passed; executable artifact target/10j2a1-permissions/dental-clinic-api-0.0.1-SNAPSHOT.jar. Both existing target and target/10j2a-verification JARs were preserved.
- Lint is not configured in this repository.
- Diff checks: passed.
- No deployment or manual browser/native-device verification performed.

## Manual checklist
1. After approved local backend activation/migration, refresh authentication. Check ADMIN and SUPER_ADMIN see Clinic Settings in desktop Manage and mobile More.
2. Confirm authorized active clinic selection is required; check a foreign clinic request is rejected.
3. For DOCTOR, RECEPTIONIST and ATTENDER, confirm menu absence, direct URL denial and HTTP 403 for reads and writes. Confirm Appointments remains available.
4. Remove VIEW at runtime and refresh the auth snapshot: settings content should unmount. Remove MANAGE while retaining VIEW: edits/modals should reset and mutation controls disappear.
5. Switch account/clinic while reads are pending; verify no prior configuration appears.
6. Verify admin weekly save, closure create/edit/remove and stale-version recovery.
7. Repeat navigation checks on mobile Web, iPhone and Android.

## Limitations
UI permissions reflect the current authenticated snapshot; remote grant changes require snapshot refresh. Backend authorization remains authoritative on requests. Manual role/device verification remains pending. No Doctor Availability, appointment availability, billing or unrelated workflows were added.
