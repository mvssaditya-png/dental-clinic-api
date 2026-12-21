INSERT INTO permission(permission_code,permission_name,module,description)
SELECT 'BILLING_CATALOGUE_'||p, 'Billing catalogue '||lower(p),'BILLING','Clinic service catalogue'
FROM (VALUES ('VIEW'),('MANAGE'),('AUDIT_VIEW')) v(p) ON CONFLICT DO NOTHING;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM role r CROSS JOIN permission p WHERE r.role_code IN ('ADMIN','SUPER_ADMIN')
AND p.permission_code IN ('BILLING_CATALOGUE_VIEW','BILLING_CATALOGUE_MANAGE','BILLING_CATALOGUE_AUDIT_VIEW') ON CONFLICT DO NOTHING;

CREATE TABLE billing_service_counter(clinic_id uuid PRIMARY KEY REFERENCES clinic, last_number bigint NOT NULL CHECK(last_number>0));
CREATE UNIQUE INDEX billing_procedure_scope ON procedure_master(clinic_id,id);
CREATE TABLE billing_service_category(
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), clinic_id uuid NOT NULL REFERENCES clinic,
 name varchar(200) NOT NULL CHECK(btrim(name)<>''), description varchar(1000),
 
 active boolean NOT NULL DEFAULT true, version bigint NOT NULL DEFAULT 0,
 created_by uuid NOT NULL REFERENCES app_user, updated_by uuid NOT NULL REFERENCES app_user,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(), updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 status_reason varchar(500), CHECK(active OR nullif(btrim(status_reason),'') IS NOT NULL),
 UNIQUE(clinic_id,id)
);
CREATE TABLE billing_service(
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), clinic_id uuid NOT NULL REFERENCES clinic,
 name varchar(200) NOT NULL CHECK(btrim(name)<>''), description varchar(1000),
 service_code varchar(32) NOT NULL, UNIQUE(clinic_id,service_code),
 category_id uuid NOT NULL, FOREIGN KEY(clinic_id,category_id) REFERENCES billing_service_category(clinic_id,id),
 procedure_id uuid, FOREIGN KEY(clinic_id,procedure_id) REFERENCES procedure_master(clinic_id,id),
 unit_price numeric NOT NULL CHECK(unit_price BETWEEN 0 AND 9999999999.99 AND scale(unit_price)<=2),
 currency varchar(3) NOT NULL CHECK(currency='INR'),
 active boolean NOT NULL DEFAULT true, version bigint NOT NULL DEFAULT 0,
 created_by uuid NOT NULL REFERENCES app_user, updated_by uuid NOT NULL REFERENCES app_user,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(), updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 status_reason varchar(500), CHECK(active OR nullif(btrim(status_reason),'') IS NOT NULL),
 UNIQUE(clinic_id,id)
);
CREATE UNIQUE INDEX billing_category_name ON billing_service_category(clinic_id,lower(btrim(name)));
CREATE INDEX billing_service_order ON billing_service(clinic_id,lower(name),id);
CREATE INDEX billing_service_category_filter ON billing_service(clinic_id,category_id,active);
CREATE INDEX billing_service_mapping ON billing_service(clinic_id,procedure_id);
CREATE TABLE billing_catalogue_audit(
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, clinic_id uuid NOT NULL REFERENCES clinic,
 resource varchar(40) NOT NULL, resource_id uuid NOT NULL, event varchar(24) NOT NULL,
 changed_by uuid NOT NULL REFERENCES app_user, changed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 previous_state jsonb, new_state jsonb NOT NULL
);
CREATE INDEX catalogue_history ON billing_catalogue_audit(clinic_id,resource,resource_id,id DESC);
CREATE FUNCTION catalogue_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Catalogue history and identities must be retained'; END $$;
CREATE TRIGGER protect_catalogue_audit BEFORE UPDATE OR DELETE OR TRUNCATE ON billing_catalogue_audit
FOR EACH STATEMENT EXECUTE FUNCTION catalogue_immutable();
CREATE FUNCTION catalogue_event() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE action text := 'CREATED';
BEGIN
 IF TG_OP='UPDATE' THEN
  IF NEW.id<>OLD.id OR NEW.clinic_id<>OLD.clinic_id OR NEW.version<>OLD.version+1
     OR to_jsonb(NEW)->>'service_code' IS DISTINCT FROM to_jsonb(OLD)->>'service_code'
  THEN RAISE EXCEPTION 'Invalid catalogue update'; END IF;
  action := CASE WHEN NEW.active<>OLD.active THEN CASE WHEN NEW.active THEN 'ACTIVATED' ELSE 'DEACTIVATED' END
    WHEN to_jsonb(NEW)->'unit_price' IS DISTINCT FROM to_jsonb(OLD)->'unit_price' THEN 'PRICE_CHANGED' ELSE 'UPDATED' END;
 END IF;
 INSERT INTO billing_catalogue_audit(clinic_id,resource,resource_id,event,changed_by,previous_state,new_state)
 VALUES(NEW.clinic_id,TG_TABLE_NAME,NEW.id,action,NEW.updated_by,to_jsonb(OLD),to_jsonb(NEW));
 RETURN NEW;
END $$;
CREATE TRIGGER record_event AFTER INSERT OR UPDATE ON billing_service FOR EACH ROW EXECUTE FUNCTION catalogue_event();
CREATE TRIGGER retain_row BEFORE DELETE OR TRUNCATE ON billing_service FOR EACH STATEMENT EXECUTE FUNCTION catalogue_immutable();
CREATE TRIGGER record_event AFTER INSERT OR UPDATE ON billing_service_category FOR EACH ROW EXECUTE FUNCTION catalogue_event();
CREATE TRIGGER retain_row BEFORE DELETE OR TRUNCATE ON billing_service_category FOR EACH STATEMENT EXECUTE FUNCTION catalogue_immutable();
