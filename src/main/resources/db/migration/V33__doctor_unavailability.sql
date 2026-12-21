-- Additive: no existing clinical or appointment rows are changed.
CREATE TABLE doctor_unavailability (
 id UUID PRIMARY KEY, clinic_id UUID NOT NULL REFERENCES clinic(id), doctor_id UUID NOT NULL,
 type VARCHAR(20) NOT NULL CHECK(type IN ('FULL_DAY','MULTI_DAY','PARTIAL_DAY')),
 start_date DATE NOT NULL, end_date DATE NOT NULL, start_time TIME, end_time TIME,
 reason TEXT NOT NULL CHECK(length(trim(reason)) BETWEEN 1 AND 2000),
 status VARCHAR(20) NOT NULL CHECK(status IN ('ACTIVE','CANCELLED')),
 version BIGINT NOT NULL CHECK(version>=1),
 effective_from TIMESTAMP NOT NULL, effective_until TIMESTAMP NOT NULL,
 created_by UUID NOT NULL REFERENCES app_user(id), created_at TIMESTAMPTZ NOT NULL,
 updated_by UUID NOT NULL REFERENCES app_user(id), updated_at TIMESTAMPTZ NOT NULL,
 cancellation_reason TEXT, cancelled_by UUID REFERENCES app_user(id), cancelled_at TIMESTAMPTZ,
 FOREIGN KEY(doctor_id,clinic_id) REFERENCES doctor_profile(id,clinic_id),
 CHECK(start_date<=end_date), CHECK(effective_from<=effective_until),
 CHECK((type='PARTIAL_DAY' AND start_date=end_date AND start_time IS NOT NULL AND end_time IS NOT NULL AND start_time<end_time)
    OR (type IN ('FULL_DAY','MULTI_DAY') AND start_time IS NULL AND end_time IS NULL)),
 CHECK(type<>'FULL_DAY' OR start_date=end_date),
 CHECK(type<>'MULTI_DAY' OR start_date<end_date),
 CHECK((status='ACTIVE' AND cancelled_at IS NULL AND cancelled_by IS NULL AND cancellation_reason IS NULL)
    OR (status='CANCELLED' AND cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL AND length(trim(cancellation_reason)) BETWEEN 1 AND 2000))
);
CREATE INDEX doctor_unavailability_range ON doctor_unavailability(clinic_id,doctor_id,start_date DESC,id DESC);
CREATE INDEX doctor_unavailability_active ON doctor_unavailability(clinic_id,doctor_id,end_date,start_date) WHERE status='ACTIVE';
CREATE TABLE doctor_unavailability_preview (
 id UUID PRIMARY KEY, clinic_id UUID NOT NULL REFERENCES clinic(id), doctor_id UUID NOT NULL,
 actor_id UUID NOT NULL REFERENCES app_user(id), record_id UUID REFERENCES doctor_unavailability(id),
 version BIGINT, proposal JSONB NOT NULL, appointments JSONB NOT NULL,
 expires_at TIMESTAMPTZ NOT NULL, consumed BOOLEAN NOT NULL DEFAULT false,
 FOREIGN KEY(doctor_id,clinic_id) REFERENCES doctor_profile(id,clinic_id)
);
CREATE INDEX doctor_unavailability_preview_expiry ON doctor_unavailability_preview(expires_at);
CREATE TABLE doctor_unavailability_audit (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(), record_id UUID NOT NULL REFERENCES doctor_unavailability(id),
 clinic_id UUID NOT NULL REFERENCES clinic(id), doctor_id UUID NOT NULL,
 actor_id UUID NOT NULL REFERENCES app_user(id), changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 event VARCHAR(40) NOT NULL, version BIGINT NOT NULL, reason TEXT NOT NULL,
 before_state JSONB, after_state JSONB NOT NULL, appointment_impact JSONB,
 FOREIGN KEY(doctor_id,clinic_id) REFERENCES doctor_profile(id,clinic_id)
);
CREATE INDEX doctor_unavailability_audit_order ON doctor_unavailability_audit(clinic_id,doctor_id,changed_at DESC,id DESC);
CREATE FUNCTION protect_doctor_unavailability() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 -- The doctor lock is also used by the application and existing assignment/deactivation paths.
 PERFORM id FROM doctor_profile WHERE id=NEW.doctor_id AND clinic_id=NEW.clinic_id FOR UPDATE;
 IF TG_OP='UPDATE' THEN
  IF NEW.id<>OLD.id OR NEW.clinic_id<>OLD.clinic_id OR NEW.doctor_id<>OLD.doctor_id
    OR NEW.created_at<>OLD.created_at OR NEW.created_by<>OLD.created_by OR NEW.version<>OLD.version+1
    OR OLD.status='CANCELLED' THEN RAISE EXCEPTION 'Invalid unavailability transition' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.status='ACTIVE' AND EXISTS(SELECT 1 FROM doctor_unavailability u WHERE u.doctor_id=NEW.doctor_id
   AND u.clinic_id=NEW.clinic_id AND u.id<>NEW.id AND u.status='ACTIVE'
   AND u.effective_from<NEW.effective_until AND u.effective_until>NEW.effective_from) THEN
  RAISE EXCEPTION 'Overlapping doctor unavailability' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER doctor_unavailability_guard BEFORE INSERT OR UPDATE ON doctor_unavailability
 FOR EACH ROW EXECUTE FUNCTION protect_doctor_unavailability();
CREATE FUNCTION audit_doctor_unavailability() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO doctor_unavailability_audit(record_id,clinic_id,doctor_id,actor_id,event,version,reason,before_state,after_state)
 VALUES(NEW.id,NEW.clinic_id,NEW.doctor_id,NEW.updated_by,
 CASE WHEN TG_OP='INSERT' THEN 'CREATED' WHEN NEW.status='CANCELLED' THEN 'CANCELLED' ELSE 'MODIFIED' END,
 NEW.version,COALESCE(NEW.cancellation_reason,NEW.reason),CASE WHEN TG_OP='INSERT' THEN NULL ELSE to_jsonb(OLD) END,to_jsonb(NEW));
 RETURN NEW;
END $$;
CREATE TRIGGER doctor_unavailability_event AFTER INSERT OR UPDATE ON doctor_unavailability
 FOR EACH ROW EXECUTE FUNCTION audit_doctor_unavailability();
CREATE TRIGGER doctor_unavailability_no_delete BEFORE DELETE ON doctor_unavailability
 FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER doctor_unavailability_no_truncate BEFORE TRUNCATE ON doctor_unavailability
 FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER doctor_unavailability_audit_immutable BEFORE UPDATE OR DELETE ON doctor_unavailability_audit
 FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER doctor_unavailability_audit_no_truncate BEFORE TRUNCATE ON doctor_unavailability_audit
 FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();
INSERT INTO permission(permission_code,permission_name,module,description) VALUES
 ('DOCTOR_UNAVAILABILITY_VIEW','View Doctor Leave','ADMIN','View clinic doctor leave records'),
 ('DOCTOR_UNAVAILABILITY_MANAGE','Manage Doctor Leave','ADMIN','Create, edit and cancel doctor leave'),
 ('DOCTOR_UNAVAILABILITY_SELF_VIEW','View Own Leave','CLINICAL','View own doctor leave only');
INSERT INTO role_permission(role_id,permission_id) SELECT r.id,p.id FROM role r CROSS JOIN permission p
 WHERE (r.role_code IN ('SUPER_ADMIN','ADMIN') AND p.permission_code IN ('DOCTOR_UNAVAILABILITY_VIEW','DOCTOR_UNAVAILABILITY_MANAGE'))
 OR (r.role_code='DOCTOR' AND p.permission_code='DOCTOR_UNAVAILABILITY_SELF_VIEW');
