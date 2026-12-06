-- Additive doctor management; legacy accounts and profile identifiers remain unchanged.
ALTER TABLE doctor_profile ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
CREATE TABLE doctor_management_audit (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(), doctor_id UUID NOT NULL REFERENCES doctor_profile(id),
 clinic_id UUID NOT NULL REFERENCES clinic(id), actor_id UUID REFERENCES app_user(id),
 changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, event VARCHAR(30) NOT NULL,
 reason VARCHAR(500), before_state JSONB, after_state JSONB NOT NULL
);
CREATE FUNCTION audit_doctor_management() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO doctor_management_audit(doctor_id,clinic_id,actor_id,event,reason,before_state,after_state)
 VALUES(NEW.id,NEW.clinic_id,NEW.updated_by,CASE WHEN TG_OP='INSERT' THEN 'CREATED' WHEN OLD.is_active IS DISTINCT FROM NEW.is_active THEN CASE WHEN NEW.is_active THEN 'ACTIVATED' ELSE 'DEACTIVATED' END ELSE 'PROFILE_UPDATED' END,
 nullif(current_setting('app.doctor_reason',true),''),CASE WHEN TG_OP='INSERT' THEN NULL ELSE to_jsonb(OLD) END,to_jsonb(NEW));
 RETURN NEW;
END $$;
CREATE TRIGGER doctor_management_audit_event AFTER INSERT OR UPDATE ON doctor_profile FOR EACH ROW EXECUTE FUNCTION audit_doctor_management();
CREATE TRIGGER immutable_doctor_audit BEFORE UPDATE OR DELETE ON doctor_management_audit FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_truncate_doctor_audit BEFORE TRUNCATE ON doctor_management_audit FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();
-- A phone reservation protects new identities without merging or modifying legacy duplicates.
CREATE TABLE doctor_phone_identity_guard (phone VARCHAR(20) PRIMARY KEY);
INSERT INTO doctor_phone_identity_guard SELECT DISTINCT phone FROM app_user WHERE phone IS NOT NULL;
CREATE FUNCTION protect_phone_identity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='UPDATE' AND NEW.phone IS NOT DISTINCT FROM OLD.phone THEN RETURN NEW; END IF;
 IF NEW.phone IS NULL THEN RETURN NEW; END IF;
 INSERT INTO doctor_phone_identity_guard(phone) VALUES(NEW.phone) ON CONFLICT DO NOTHING;
 PERFORM phone FROM doctor_phone_identity_guard WHERE phone=NEW.phone FOR UPDATE;
 IF EXISTS(SELECT 1 FROM app_user WHERE phone=NEW.phone AND id<>NEW.id) THEN RAISE EXCEPTION 'Identity cannot be provisioned' USING ERRCODE='23505'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER prevent_new_duplicate_phone BEFORE INSERT OR UPDATE OF phone ON app_user FOR EACH ROW EXECUTE FUNCTION protect_phone_identity();
INSERT INTO permission(permission_code,permission_name,module,description) VALUES
 ('DOCTOR_DIRECTORY_VIEW','View Doctor Directory','ADMIN','View scheduling directory without private contact details'),
 ('DOCTOR_SELF_VIEW','View Own Doctor Profile','ADMIN','View own professional profile');
INSERT INTO role_permission(role_id,permission_id) SELECT r.id,p.id FROM role r CROSS JOIN permission p
 WHERE (r.role_code IN ('SUPER_ADMIN','ADMIN','RECEPTIONIST') AND p.permission_code='DOCTOR_DIRECTORY_VIEW') OR (r.role_code='DOCTOR' AND p.permission_code='DOCTOR_SELF_VIEW');
-- Serialize new assignments and clinical starts against deactivation. No existing rows change.
CREATE FUNCTION require_active_assigned_doctor() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE enabled BOOLEAN;
BEGIN
 SELECT is_active INTO enabled FROM doctor_profile WHERE id=NEW.doctor_id AND clinic_id=NEW.clinic_id FOR UPDATE;
 IF enabled IS DISTINCT FROM true THEN RAISE EXCEPTION 'Doctor is not available for new assignments' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER active_doctor_appointment BEFORE INSERT OR UPDATE OF doctor_id ON appointment FOR EACH ROW EXECUTE FUNCTION require_active_assigned_doctor();
CREATE TRIGGER active_doctor_consultation BEFORE INSERT ON consultation FOR EACH ROW EXECUTE FUNCTION require_active_assigned_doctor();
