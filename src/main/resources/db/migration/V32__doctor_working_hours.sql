-- Absence of a row means FOLLOW_CLINIC_HOURS, version 0. No existing doctor is rewritten.
ALTER TABLE doctor_profile ADD CONSTRAINT doctor_profile_id_clinic_unique UNIQUE (id,clinic_id);
CREATE TABLE doctor_weekly_schedule (
 doctor_id UUID PRIMARY KEY,
 clinic_id UUID NOT NULL REFERENCES clinic(id),
 mode VARCHAR(30) NOT NULL CHECK(mode IN ('FOLLOW_CLINIC_HOURS','CUSTOM_HOURS')),
 custom_days JSONB,
 version BIGINT NOT NULL CHECK(version>=1),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 created_by UUID NOT NULL REFERENCES app_user(id),
 updated_by UUID NOT NULL REFERENCES app_user(id),
 FOREIGN KEY (doctor_id,clinic_id) REFERENCES doctor_profile(id,clinic_id),
 CHECK(custom_days IS NULL OR (jsonb_typeof(custom_days)='array' AND jsonb_array_length(custom_days)=7)),
 CHECK(mode<>'CUSTOM_HOURS' OR custom_days IS NOT NULL)
);
CREATE INDEX doctor_weekly_schedule_clinic ON doctor_weekly_schedule(clinic_id,doctor_id);
CREATE TABLE doctor_schedule_audit (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 doctor_id UUID NOT NULL, clinic_id UUID NOT NULL,
 actor_id UUID NOT NULL REFERENCES app_user(id),
 changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 before_state JSONB, after_state JSONB NOT NULL,
 FOREIGN KEY (doctor_id,clinic_id) REFERENCES doctor_profile(id,clinic_id)
);
CREATE INDEX doctor_schedule_audit_order ON doctor_schedule_audit(clinic_id,doctor_id,changed_at DESC,id DESC);
CREATE FUNCTION audit_doctor_schedule() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO doctor_schedule_audit(doctor_id,clinic_id,actor_id,before_state,after_state)
 VALUES(NEW.doctor_id,NEW.clinic_id,NEW.updated_by,
 CASE WHEN TG_OP='INSERT' THEN NULL ELSE to_jsonb(OLD) END,to_jsonb(NEW));
 RETURN NEW;
END $$;
CREATE TRIGGER doctor_schedule_audit_event AFTER INSERT OR UPDATE ON doctor_weekly_schedule
 FOR EACH ROW EXECUTE FUNCTION audit_doctor_schedule();
CREATE TRIGGER immutable_doctor_schedule_audit BEFORE UPDATE OR DELETE ON doctor_schedule_audit
 FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_truncate_doctor_schedule_audit BEFORE TRUNCATE ON doctor_schedule_audit
 FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_delete_doctor_schedule BEFORE DELETE ON doctor_weekly_schedule
 FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_truncate_doctor_schedule BEFORE TRUNCATE ON doctor_weekly_schedule
 FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();

INSERT INTO permission(permission_code,permission_name,module,description) VALUES
 ('DOCTOR_SCHEDULE_VIEW','View Doctor Working Hours','ADMIN','View clinic doctor weekly configuration'),
 ('DOCTOR_SCHEDULE_MANAGE','Manage Doctor Working Hours','ADMIN','Configure clinic doctor weekly working hours'),
 ('DOCTOR_SCHEDULE_SELF_VIEW','View Own Working Hours','CLINICAL','View own configured and effective weekly hours');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM role r CROSS JOIN permission p
WHERE (r.role_code IN ('SUPER_ADMIN','ADMIN') AND p.permission_code IN ('DOCTOR_SCHEDULE_VIEW','DOCTOR_SCHEDULE_MANAGE'))
 OR (r.role_code='DOCTOR' AND p.permission_code='DOCTOR_SCHEDULE_SELF_VIEW');
