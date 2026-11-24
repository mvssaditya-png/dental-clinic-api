CREATE TABLE performed_procedure (
 id UUID PRIMARY KEY, clinic_id UUID NOT NULL REFERENCES clinic(id),
 patient_id UUID NOT NULL REFERENCES patient(id), consultation_id UUID NOT NULL REFERENCES consultation(id),
 procedure_id UUID NOT NULL REFERENCES procedure_master(id), procedure_name VARCHAR(200) NOT NULL,
 procedure_code VARCHAR(50) NOT NULL, treatment_plan_item_id UUID REFERENCES treatment_plan_item(id),
 anatomical_scope VARCHAR(20) NOT NULL CHECK(anatomical_scope IN ('TEETH','AREA','WHOLE_MOUTH')),
 anatomical_site VARCHAR(255), performed_at TIMESTAMP, doctor_id UUID NOT NULL REFERENCES doctor_profile(id),
 clinical_notes TEXT, status VARCHAR(25) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','COMPLETED','ENTERED_IN_ERROR')),
 version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL,
 created_by UUID NOT NULL REFERENCES app_user(id), updated_by UUID NOT NULL REFERENCES app_user(id),
 error_reason TEXT, error_at TIMESTAMP, error_by UUID REFERENCES app_user(id),
 CHECK(status='DRAFT' OR performed_at IS NOT NULL),
 CHECK((status='ENTERED_IN_ERROR')=(error_reason IS NOT NULL AND error_at IS NOT NULL AND error_by IS NOT NULL)),
 CHECK(anatomical_scope='WHOLE_MOUTH' OR length(btrim(anatomical_site))>0)
);
CREATE INDEX idx_performed_consultation ON performed_procedure(clinic_id,consultation_id,created_at DESC,id DESC);
CREATE INDEX idx_performed_plan_item ON performed_procedure(treatment_plan_item_id) WHERE treatment_plan_item_id IS NOT NULL;
CREATE TABLE performed_procedure_audit (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(), performed_procedure_id UUID NOT NULL REFERENCES performed_procedure(id),
 clinic_id UUID NOT NULL REFERENCES clinic(id), actor_id UUID NOT NULL REFERENCES app_user(id),
 operation VARCHAR(30) NOT NULL, changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 before_state JSONB, after_state JSONB NOT NULL, reason TEXT
);
CREATE FUNCTION protect_performed_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Performed procedure history cannot be changed or deleted'; END $$;
CREATE TRIGGER immutable_performed_audit BEFORE UPDATE OR DELETE ON performed_procedure_audit FOR EACH ROW EXECUTE FUNCTION protect_performed_history();
CREATE TRIGGER no_truncate_performed_audit BEFORE TRUNCATE ON performed_procedure_audit FOR EACH STATEMENT EXECUTE FUNCTION protect_performed_history();
CREATE TRIGGER no_delete_performed BEFORE DELETE ON performed_procedure FOR EACH ROW EXECUTE FUNCTION protect_performed_history();
CREATE TRIGGER no_truncate_performed BEFORE TRUNCATE ON performed_procedure FOR EACH STATEMENT EXECUTE FUNCTION protect_performed_history();
CREATE FUNCTION protect_completed_performed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.status<>'DRAFT' AND (OLD.status<>'COMPLETED' OR NEW.status<>'ENTERED_IN_ERROR'
 OR (to_jsonb(OLD)-ARRAY['status','version','updated_at','updated_by','error_reason','error_at','error_by'])
 IS DISTINCT FROM (to_jsonb(NEW)-ARRAY['status','version','updated_at','updated_by','error_reason','error_at','error_by'])) THEN
 RAISE EXCEPTION 'Completed procedure clinical values are immutable'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER protect_completed_performed BEFORE UPDATE ON performed_procedure FOR EACH ROW EXECUTE FUNCTION protect_completed_performed();
CREATE FUNCTION audit_performed_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO performed_procedure_audit(performed_procedure_id,clinic_id,actor_id,operation,before_state,after_state,reason)
 VALUES(NEW.id,NEW.clinic_id,NEW.updated_by,CASE WHEN TG_OP='INSERT' THEN 'CREATE' WHEN OLD.status<>NEW.status THEN NEW.status ELSE 'UPDATE' END,
 CASE WHEN TG_OP='INSERT' THEN NULL ELSE to_jsonb(OLD) END,to_jsonb(NEW),NEW.error_reason);
 RETURN NEW;
END $$;
CREATE TRIGGER audit_performed_change AFTER INSERT OR UPDATE ON performed_procedure FOR EACH ROW EXECUTE FUNCTION audit_performed_change();
