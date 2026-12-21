# Step 10K.1A — Service and price catalogue backend

## Design and files

- src/main/resources/db/migration/V35__billing_catalogue.sql adds billing_service_category, billing_service, billing_service_counter and billing_catalogue_audit, scoped keys, indexes, triggers and permissions. No services or categories are seeded. The unique procedure_master(clinic_id,id) index supports a composite foreign key. Existing clinical rows remain intact. Plan index build locks before production rollout.
- src/main/java/com/dentalclinic/catalogue/CatalogueController.java uses Spring transactions, TenantClinicResolver, authenticated authorities, JdbcTemplate and record DTOs. No entity graphs or individual row lookups on list pages.
- src/test/java/com/dentalclinic/consultation/CatalogueDatabaseTest.java uses the isolated lifecycle fixture.
- This report documents the API for Step 10K.1B.

Categories are unique by trimmed case-insensitive name per clinic. Services may share a name or procedure. A service can stand alone or reference an active same-clinic procedure_master definition. No link to an individual performed procedure is used. Treatment Plan prices, procedure_price and performed records are independent. No invoice or charge is generated. Future billing must revalidate active eligibility and snapshot code, description, price and currency at the appropriate stage. Never derive past charges from current prices.

## HTTP contract

Use either /api/billing/service-categories or /api/billing/services as the base. Send clinicId as a query parameter on every request. Bound users resolve to their own active clinic. Explicit mismatches are rejected. Platform users must supply an active clinic.

| Method and suffix | Operation | Required authority |
|---|---|---|
| GET base | List | BILLING_CATALOGUE_VIEW |
| GET /{id} | Detail including inactive records | BILLING_CATALOGUE_VIEW |
| POST base | Create active record, HTTP 201 | BILLING_CATALOGUE_MANAGE |
| PUT /{id} | Replace editable fields | BILLING_CATALOGUE_MANAGE |
| PATCH /{id}/status | Activate or deactivate | BILLING_CATALOGUE_MANAGE |
| GET /{id}/audit | Read event snapshots | BILLING_CATALOGUE_AUDIT_VIEW |

ADMIN and SUPER_ADMIN receive all three grants. DOCTOR and RECEPTIONIST require explicit VIEW grants to read. ATTENDER receives none. No other default grants. Each operation checks its dedicated authority independently. No appointment or clinical authority grants catalogue access.

List query parameters are search (literal case-insensitive substring of name or service code), active, page (default 0), size (default 20, range 1–100). Services also accept categoryId and procedureId. Order is lower(name), id. Audit uses descending event ID. Both return content, page, size, totalElements, totalPages. Search uses literal strpos so % and _ have no wildcard meaning. Counts and results use the same repeatable-read transaction.

Example category POST or PUT body

```json
{"name":"Consultation","description":"Professional visit"}
```

Example service POST or PUT body

```json
{"name":"Initial visit","description":null,"categoryId":"11111111-1111-4111-8111-111111111111","unitPrice":450.00,"currency":"INR","procedureId":null}
```

Illustrative service response

```json
{"id":"22222222-2222-4222-8222-222222222222","clinicId":"33333333-3333-4333-8333-333333333333","name":"Initial visit","description":null,"active":true,"version":0,"createdBy":"44444444-4444-4444-8444-444444444444","createdAt":"2026-12-21T06:00:00Z","updatedBy":"44444444-4444-4444-8444-444444444444","updatedAt":"2026-12-21T06:00:00Z","serviceCode":"SRV0001","categoryId":"11111111-1111-4111-8111-111111111111","unitPrice":450.00,"currency":"INR","procedureId":null}
```

Category responses use the same common fields with service-only fields null. Names require 1–200 characters, descriptions up to 1000. Status PATCH accepts {"active":false,"reason":"Retired"} or {"active":true}. Deactivation requires a nonblank reason up to 500 characters for both resources. No delete API. Active services prevent category deactivation. Service creation, edits and reactivation validate active category, optional procedure and INR clinic currency. Existing inactive rows remain visible. Later clinical definition changes do not cascade. Future selection must independently validate current mapping and clinic currency.

## Integrity and frontend integration

Use BigDecimal and PostgreSQL numeric with explicit scale and range checks to reject rounding before storage. Allow 0 through 9999999999.99 with at most two fractional digits. Store scale 2. Omitted currency defaults to INR. Honor clinic_settings.currency if configured, reject unsupported currencies and use INR when no settings row exists. No conversion or tax assumptions.

POST allocates SRV0001 onward via atomic per-clinic counter upsert, retaining codes after deactivation. Existing Treatment Plan numbering was unsuitable for concurrent allocation. Only service creates contend on that counter. Updates lock the target first, then share-lock eligible category, procedure and clinic settings where relevant. Category deactivation locks the category and checks active references without locking service rows. Concurrent service creation or activation must pass the same category lock. No clinic-wide write lock.

Use the returned version in quoted If-Match (initial "0") on PUT and PATCH. Missing gives 428, malformed 400, stale 412. Reload and review before retry. Invalid inputs return 400, duplicate category or active references 409, denied authority 403, missing scoped record 404. Reconcile uncertain writes via reads. Do not repeat POST automatically.

Audit entries include id, clinicId, resourceId, event, changedBy, changedAt, previousState and newState. Snapshots use database column names including unit_price, currency, category_id, procedure_id, version and status_reason. CREATED, UPDATED, PRICE_CHANGED, ACTIVATED and DEACTIVATED are recorded by transactional triggers. Compare snapshots for simultaneous mapping/category and price changes. Database triggers reject audit update, delete and truncate and prevent ordinary record deletion and code changes. Administrative database owners retain privileged control.

## Verification

Only local PostgreSQL dental_clinic_v18_verification_10h2_10k1a was created and migrated. Focused run passed 49 including 30 inherited consultation tests and 19 catalogue cases. Tests exercise Spring transactional methods and PostgreSQL directly. Live HTTP acceptance remains pending.

Full Maven run discovered 811, passed 668, skipped 142 and failed one with zero errors. DoctorUnavailabilityDatabaseTest.sameDayFullLeaveStartsNow saw UPCOMING instead of ONGOING. The unchanged doctor leave class passed on rerun. This timing-sensitive failure remains unexplained. Latest consolidated results are 669 passed and 142 skipped, without double counting retries. No clean single full run is claimed.

Opt-in fixtures skipped for OTP, Web sessions, Case Sheet entries and migration, clinic integration, clinical visits, consultation discovery, odontogram configuration and mutation, and Treatment Plan items and migration. OdontogramArchiveDatabaseTest was separately excluded because its isolated V21 database requirement differs from the lifecycle fixture. These dedicated database regressions are unverified here.

Separate Maven output target/10k1a-verification contains the executable Spring Boot JarLauncher package. Logs under target/10k1a-{focused,full,retry}.log. No running artifact was replaced. No frontend, shared database, invoicing or payment changes.

