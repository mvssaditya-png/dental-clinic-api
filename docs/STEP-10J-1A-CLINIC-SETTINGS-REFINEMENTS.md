# Step 10J.1A — Clinic Settings refinements

## Inspection before changes

The original implementation has no maximum session count. V28 stores a complete versioned weekly JSON aggregate and independent dated closures with immutable audit snapshots. Validation checks ranges/overlaps but frontend weekly validation returns early for unconfigured days, hiding errors in other days. Existing horizontal time selectors expand rows. A shared refresh/error/save state unnecessarily couples both sections.

The previously reported API failure was traced to an old running JAR lacking ClinicScheduleController and V28. On this inspection, the running process uses target/10j-package/dental-clinic-api-0.0.1-SNAPSHOT.jar; local dental_clinic_test_db reports V27 and V28 successfully applied. Read-only aggregate inspection found zero days with more than five sessions. No clinical records or credentials were printed, and no database changes were made by this inspection. Authenticated browser HTTP reproduction remains to be confirmed; do not infer any new error is the historical old-JAR issue.

## Compatibility and policy

New/changed day configurations will be limited to five sessions. Existing longer days are preserved and may be carried unchanged through complete weekly saves, checked against authoritative data under the clinic lock. Editing such a day requires explicit reduction to five; no truncation, schema migration or forced rewrite. Reads remain unrestricted. Same-day closure changes remain disallowed: closure date must be strictly after the clinic-local current date, including when editing/removing an existing closure.

Implementation/verification results follow after testing.

## Root cause and API verification

The earlier error was caused by running target/dental-clinic-api-0.0.1-SNAPSHOT.jar, an old artifact containing neither the Clinic Settings controller nor V28. The separate Step 10J package contains both. During this refinement the user confirmed both Working Hours and Holidays now load successfully after using the correct build. No current authentication or clinic-scope failure was reproduced, so no authentication/security rules were changed.

New HTTP-level integration tests exercise actual Spring MVC routing/serialization and method authorization with the test security context: both GET endpoints return 200; forged earlier/equal end times and six-session weekly bodies return 400 without persistence; five sessions save successfully. These supplement existing service/database isolation, permissions, overlap, version and rollback tests. They do not claim a captured authenticated production-browser HTTP trace.

## Session limit and existing-data compatibility

Previous limit: none (apart from valid, nonoverlapping minute ranges). Updated policy: MAX_SESSIONS_PER_DAY = 5 in backend ScheduleValidation and frontend schedule.ts.

The backend validates against the current saved week under the clinic transaction lock after checking If-Match. A pre-existing longer day may pass through unchanged while other days change. Reordering an identical set of sessions is equivalent because both sides are sorted. A changed/new longer day is rejected. Explicit reduction to five is permitted; no truncation or migration is performed. Frontend reads likewise accept legacy data, show all sessions and a compatibility notice, disable Add at five or more, and prevent copying longer days. Regression tests seed a six-session legacy configuration only in the isolated verification database and prove retained reads/unchanged carry-through plus rejection of changes that retain six sessions.

The local development metadata check found zero stored days exceeding five. This is not a claim about other installations or production data.

## UI and reliability changes

- Working Hours is the default tab; Holidays & Closures is separate and only the selected tab's content renders. Weekly drafts live above both tabs and survive switching or closure saves.
- One weekly card contains seven divided compact rows/sections. Day identity, Open/Closed controls, session fields, count, Add/Remove and Apply to Other Days stay grouped. No predefined working days or hours.
- Selecting Open on an empty day adds one blank session. Range errors are calculated per day immediately, even while other days are unconfigured. Complete invalid ranges are prioritized over incomplete session messages. Adjacent sessions remain allowed.
- Save/Discard use a non-overlay footer inside AppShell content, above mobile navigation, with safe-area padding. Save is disabled for invalid, incomplete, unchanged, busy or unreconciled state.
- Apply to Other Days uses a modal with source summary, six initially unchecked destinations, Select all/Clear selection, Cancel/Apply, and replacement confirmation. Valid explicitly closed days can be copied. Values are deep copied and only modify local draft state.
- Closure filters have visible labels, Clear Filters and a compact refresh icon. Records use a table-style desktop row and stacked mobile card layout with separate Edit and Remove controls. Dates and AM/PM hours are human-readable.
- Closure Add/Edit uses the established dialog, one name/reason field, date calendar and Full/Partial controls. Partial ranges validate immediately; errors and recoverable drafts stay visible. Removal retains confirmation and version protection.
- Weekly and closure reads have independent loading/error/notice state. Failed loads never become empty configuration. List refresh failures retain previously loaded records; drafts remain intact. Errors distinguish session expiry, authorization, network, server failure and stale versions without exposing stack traces.
- Synchronous duplicate guards, account/clinic remount protection, authoritative reconciliation, quoted If-Match, unsaved navigation warnings and no automatic mutation retry remain intact. Recovery must finish before switching away from an uncertain/blocked mutation.

## Time/calendar picker implementation

Shared components/ui/TimePickerDialog.tsx and time-value.ts provide reusable conversion and a compact modal. There are 1–12 hour choices, AM/PM controls, editable hour/minute fields (including Web keyboard entry), and 00/15/30/45 shortcuts. Every minute remains valid. Midnight/noon/evening and all 1,440 minutes round-trip in tests. Cancel never commits; Use time is the sole commit action. End-time selection rejects values not later than the selected start. Changing a start never silently changes an end.

The screen swaps between one active dialog at a time for closure form, date picker, time picker, copy and confirmations. Form state lives outside those dialogs. This avoids nested modal focus/scroll stacks and expanding the schedule row. ClosureDateDialog reuses the existing calendarDays/shiftMonth/date-format helpers. Date filters continue using CalendarDateField. No dependencies or unrelated appointment time controls changed.

These are cross-platform React Native modal controls, not native OS picker chrome. They use existing keyboard-avoidance and focus conventions. Physical-device accessibility remains a manual check.

## Same-day closure policy (unchanged)

Create/update/remove require dates strictly after the authoritative clinic-local current date. An existing future closure cannot be moved onto today; today's entries cannot be edited or removed. This phase does not relax that rule.

A separately approved enhancement could allow authorized CLINIC_SETTINGS_MANAGE users to add a reasoned emergency closure for the remaining part of today, with start >= current clinic-local time, end > start, overlap checks and immutable before/after audit. It should require a concrete reason (using or explicitly extending the existing name/reason contract), expected-version protection for edits/removal, and an explicit review of any affected appointments. Existing appointments must remain untouched; no cancellation, rescheduling or backdating should occur automatically. Full-day same-day semantics and correction rules require explicit policy approval before implementation.

## API and migration impact

No new endpoint, DTO field, permission, grant or migration. V28 remains unchanged. The only backend behavior change is rejecting more than five sessions on new/changed days, with the compatibility exception described above. Same-day policy, audit, clinic isolation and clinical workflows are preserved.

The updated backend is packaged at target/10j1a-package/dental-clinic-api-0.0.1-SNAPSHOT.jar. Both target/dental-clinic-api-0.0.1-SNAPSHOT.jar and the running target/10j-package JAR were hash-checked and left unchanged. To activate the new policy locally, stop the existing backend in its own terminal and use:

```powershell
.\scripts\Start-LocalWeb.ps1 -LocalOtpConsole -JarPath 'target/10j1a-package/dental-clinic-api-0.0.1-SNAPSHOT.jar'
```

No deployment or shared/production database changes were performed.

## Files changed in this refinement

Backend:
- src/main/java/com/dentalclinic/clinic/scheduling/ScheduleValidation.java
- src/main/java/com/dentalclinic/clinic/scheduling/ClinicScheduleService.java
- src/test/java/com/dentalclinic/consultation/ClinicScheduleDatabaseTest.java
- docs/STEP-10J-1A-CLINIC-SETTINGS-REFINEMENTS.md

Frontend:
- src/features/clinic-schedule/ClinicScheduleScreen.tsx
- src/features/clinic-schedule/TimeField.tsx
- src/features/clinic-schedule/schedule.ts
- src/features/clinic-schedule/ClosureDateDialog.tsx
- src/features/clinic-schedule/configuration-error.ts
- src/components/ui/TimePickerDialog.tsx
- src/components/ui/time-value.ts
- tests/clinic-schedule.test.ts

All unrelated Step 10I/10J working-tree changes were preserved.

## Test results

- Focused PostgreSQL run: 98 passed, zero failures/errors/skips (45 clinic configuration class tests including inherited lifecycle tests, plus 53 Performed Procedures tests).
- Broad backend suite: 498 discovered; 374 passed, 124 opt-in skipped, zero failures/errors. Existing separately configured OdontogramArchiveDatabaseTest exclusion retained; it was not run in this suite.
- Focused frontend: 34 passed, zero failures/skips.
- Full frontend: 1,529 passed, zero failures/skips.
- TypeScript: passed.
- Expo Web export: passed, temporary output only.
- Separate-output Maven verify/package: passed; tests are separately reported above, packaging used -DskipTests.
- Lint attempted: unavailable because package.json has no lint script; no tooling dependencies added.
- Final diff and new-file whitespace checks performed before delivery.

Tests include conversion/validation/API logic and source-level UI contracts. They do not simulate a full rendered browser/device session. No manual browser or physical-device verification is claimed. The user confirmed successful API loading; that is distinct from agent visual testing.

## Manual Web / iPhone / Android checklist

1. After starting the new JAR, refresh Clinic Settings. Check desktop, tablet and browser viewports 320px, 375px and 390px: no page overflow, aligned/wrapping controls, accessible footer above navigation.
2. Confirm initial days stay Unconfigured. Open Sunday: exactly one blank row appears. Enter noon/midnight, PM hours and a non-quarter minute such as 07. Cancel the picker and verify original values remain.
3. Enter an end before/equal to start while other days are blank; check immediate day error and disabled Save. Change a start past an existing end: no silent adjustment. Check overlapping, duplicate and adjacent sessions.
4. Add five sessions; Add must disable. Configure Saturday/Sunday working and an arbitrary weekday closed; save/reload. Verify all seven days remain independently configurable.
5. Apply a valid open or closed day to other days. Verify no destinations preselected, source excluded, replacement confirmation, independent copied values and no server save until Save Working Hours.
6. Switch tabs with unsaved weekly changes, edit/save a closure, and return: weekly changes must remain. Test Discard, browser/native Back, refresh warnings and modal Escape/focus restoration.
7. Verify labelled date filters, Clear Filters, empty/loading/error states, paginated closure records and full/partial closure dialogs. Test future dates and rejected same-day dates, duplicates and overlaps.
8. Use two tabs to trigger stale schedule/closure updates. Interrupt a save response and use read-only Check latest state; verify no duplicate write. Switch clinic/account during reads and ensure no stale data appears.
9. Verify read-only permission users see no mutation controls; inspect denied API mutations and wrong-clinic requests. Confirm appointment/clinical records are unchanged.

## Outstanding limitations

Live viewport measurements, keyboard/screen-reader traversal and physical iPhone/Android testing remain pending. The Computer Use runtime required by the installed skill is not exposed in this session; no substitute visual test is claimed. Same-day emergency closures remain a separate policy enhancement. No Doctor Availability, slot generation/filtering, booking redesign or billing work was started.
