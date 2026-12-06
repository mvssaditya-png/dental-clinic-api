CREATE TABLE clinic_weekly_schedule (
 clinic_id UUID PRIMARY KEY REFERENCES clinic(id), version BIGINT NOT NULL CHECK(version>=1),
 days JSONB NOT NULL CHECK(jsonb_typeof(days)='array' AND jsonb_array_length(days)=7),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 created_by UUID NOT NULL REFERENCES app_user(id), updated_by UUID NOT NULL REFERENCES app_user(id)
);
CREATE TABLE clinic_closure (
 id UUID PRIMARY KEY, clinic_id UUID NOT NULL REFERENCES clinic(id), closure_date DATE NOT NULL,
 name VARCHAR(200) NOT NULL CHECK(length(btrim(name))>0), full_day BOOLEAN NOT NULL,
 start_time TIME, end_time TIME, version BIGINT NOT NULL DEFAULT 1 CHECK(version>=1),
 removed BOOLEAN NOT NULL DEFAULT false,
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 created_by UUID NOT NULL REFERENCES app_user(id), updated_by UUID NOT NULL REFERENCES app_user(id),
 CHECK((full_day AND start_time IS NULL AND end_time IS NULL) OR
 (NOT full_day AND start_time IS NOT NULL AND end_time IS NOT NULL AND start_time<end_time))
);
CREATE INDEX clinic_closure_dates ON clinic_closure(clinic_id,closure_date,id) WHERE NOT removed;
CREATE TABLE clinic_schedule_audit (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(), clinic_id UUID NOT NULL REFERENCES clinic(id),
 entity_type VARCHAR(30) NOT NULL, entity_id UUID NOT NULL, actor_id UUID NOT NULL REFERENCES app_user(id),
 changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, before_state JSONB, after_state JSONB NOT NULL
);
CREATE FUNCTION audit_clinic_schedule() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO clinic_schedule_audit(clinic_id,entity_type,entity_id,actor_id,before_state,after_state)
 VALUES(NEW.clinic_id,TG_TABLE_NAME,CASE WHEN TG_TABLE_NAME='clinic_weekly_schedule' THEN NEW.clinic_id ELSE (to_jsonb(NEW)->>'id')::uuid END,
 NEW.updated_by,CASE WHEN TG_OP='INSERT' THEN NULL ELSE to_jsonb(OLD) END,to_jsonb(NEW));
 RETURN NEW;
END $$;
CREATE TRIGGER audit_weekly_schedule AFTER INSERT OR UPDATE ON clinic_weekly_schedule FOR EACH ROW EXECUTE FUNCTION audit_clinic_schedule();
CREATE TRIGGER audit_closure AFTER INSERT OR UPDATE ON clinic_closure FOR EACH ROW EXECUTE FUNCTION audit_clinic_schedule();
CREATE FUNCTION protect_clinic_schedule_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Clinic configuration history cannot be deleted or changed'; END $$;
CREATE TRIGGER immutable_schedule_audit BEFORE UPDATE OR DELETE ON clinic_schedule_audit FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_truncate_schedule_audit BEFORE TRUNCATE ON clinic_schedule_audit FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_delete_closure BEFORE DELETE ON clinic_closure FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
