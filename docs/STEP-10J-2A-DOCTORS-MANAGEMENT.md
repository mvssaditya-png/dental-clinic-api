# Step 10J.2A — Doctors Management

Status: architecture inspection completed; implementation stopped for identity/provisioning scope clarification. No application files or database changes made for this step. Existing uncommitted work preserved.

## Findings and evidence

- `user/entity/AppUser.java`: an account has one nullable `clinic_id`. There is no separate clinic-membership entity in the inspected application model.
- `doctor/entity/DoctorProfile.java`: a professional profile has one required clinic and one user. V4 enforces UNIQUE(user_id). Professional fields already include registration number, qualification, specialization, designation, experience years, consultation fee and bio. No duplicate doctor entity is needed.
- `doctor/service/DoctorService.java`: createDoctor always creates an ACTIVE AppUser, unverified phone/email, assigns DOCTOR, and creates an active profile atomically. It has no existing-account association branch. Duplicate phone checks are clinic-scoped, not global.
- `auth/service/OtpService.java`: OTP login finds all active users by phone, then rejects more than one match with “This mobile number is associated with multiple accounts.” Thus creating the same phone under a second clinic can break login rather than provide a shared identity.
- `security/entity/UserRole.java`: role assignment belongs to a user; it has no independent clinic-membership scope.
- `clinic/service/TenantClinicResolver.java`: clinic users resolve to their account's clinic; platform users must supply clinic context. New routes must also reject inconsistent supplied clinic/record identities rather than trusting client IDs.
- `doctor/controller/DoctorController.java`: POST /api/doctors requires USER_CREATE; GET list/detail require USER_VIEW. Existing list is active-only and unpaginated and returns DoctorResponse contact fields. No profile update, activation or deactivation endpoint exists in this controller.
- `doctor/repository/DoctorProfileRepository.java`: a minimal booking projection already returns ID, names and specialization for active clinic doctors. Retain this API rather than broadening scheduling access to private contact information.
- `appointment/service/AppointmentService.java`: creation validates doctor clinic and active state. A future deactivation implementation needs shared synchronization with appointment assignment, not just an unsynchronized check-then-deactivate.
- `consultation/entity/Consultation.java` and schema migrations retain references to DoctorProfile. IDs and historical references must remain intact.
- `src/navigation/app-navigation.ts`: Doctors points to /users. `app/(app)/(main)/users.tsx` is a Users placeholder. Route-access and shell icon mappings also reference /users. Existing frontend doctors.view/create map to USER_VIEW/USER_CREATE.

## Decision needed before application changes

The requested distinction between global identity, professional profile and clinic membership is not represented by separate memberships today. A cross-clinic association feature would require a significant identity/authorization model change, which the request explicitly says to stop and explain first.

Recommended bounded option for this step: retain existing single-clinic identity semantics. Do not support cross-clinic doctor association yet and do not create a second account/profile for an existing identity. Add a generic, privacy-preserving provisioning rejection when an existing account cannot be safely reused. Reuse an eligible account only within its current clinic through an explicitly authorized association flow. Do not alter its credentials or existing roles as a side effect of profile editing. Any role assignment must remain confined to the authorized provisioning operation.

Alternative: first design a global user/doctor identity with clinic memberships, membership-scoped roles/status and migration of current relationships. This touches authentication and authorization assumptions and should not be slipped into a management-screen change.

The existing active-account creation is an established endpoint, but its duplicate-identity behavior must be hardened before exposing a new Add Doctor UI. No default passwords or alternative authentication should be introduced.

## Proposed implementation after scope decision

1. Preserve current IDs and booking APIs. Add paginated management discovery with explicit clinic scoping, escaped search, status filtering, deterministic name/ID sorting and size 20/max100.
2. Separate safe directory fields from authorized contact details and own-profile reads. Use effective permissions; add narrowly scoped permissions only where USER_VIEW/USER_EDIT would overexpose account information. Preserve admin clinic isolation.
3. Add profile version checks and immutable management audit using the next available migration (V29 appears next after V28; recheck before writing). Do not modify historical migrations.
4. Harden provisioning/association for the approved identity scope. Keep phone/login identity read-only during ordinary profile edits; only edit supported professional fields.
5. Add versioned activate/deactivate with reason and explicit confirmation. Lock doctor assignment paths consistently, reject unresolved future appointments and active clinical workflows, preserve all appointments and account status.
6. Implement /doctors, detail/create/edit routes with preserved list filters/page and existing navigation patterns. Retain /users compatibility rather than silently repurposing legitimate user management.
7. Add focused authorization, database concurrency/audit, booking compatibility and frontend regressions; run TypeScript, export, separate-output package and diff checks.

## Implemented functionality / API / migration changes

None. Only this requested report was created. No database was read or migrated, no running JAR replaced, no accounts provisioned and no backend/frontend behavior changed.

## Tests and visual verification

No tests/builds run for this inspection-only stop; there is no new implementation to validate. Test totals from Step 10J.1B must not be represented as Step 10J.2A verification. No manual browser/device verification performed. Visual acceptance pending.

## Planned manual checklist

- Desktop/tablet/320/375/390px list, filters, status chips and pagination.
- Add/Edit errors, unsaved Cancel, duplicate submit and confirmed navigation.
- Profile privacy for administrator, own-doctor and receptionist directory access.
- Cross-clinic/forged identifiers and account/clinic switching during requests.
- Duplicate identity rejection without another-clinic disclosure.
- Deactivation with future appointments/active consultation blocked; successful reasoned status changes preserve historical records and account login status.
- Appointment doctor picker excludes inactive profiles for new assignment while historical records remain visible.
- Version conflicts, uncertain outcomes, read-only reconciliation and audit integrity.
- Native keyboard, safe-area footer, back behavior and browser direct URLs.

Do not proceed to working hours, leaves, appointment availability, billing or other later phases.
