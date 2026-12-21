-- Additive configuration and reservation review version. No historical interval is rewritten.
CREATE TABLE clinic_slot_configuration (
 clinic_id UUID PRIMARY KEY REFERENCES clinic(id),
 slot_interval_minutes INTEGER NOT NULL CHECK(slot_interval_minutes IN (5,10,15,20,30,60)),
 version BIGINT NOT NULL CHECK(version>=1),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 created_by UUID NOT NULL REFERENCES app_user(id), updated_by UUID NOT NULL REFERENCES app_user(id)
);
CREATE FUNCTION audit_clinic_slot_configuration() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO clinic_schedule_audit(clinic_id,entity_type,entity_id,actor_id,before_state,after_state)
 VALUES(NEW.clinic_id,'clinic_slot_configuration',NEW.clinic_id,NEW.updated_by,
 CASE WHEN TG_OP='INSERT' THEN NULL ELSE to_jsonb(OLD) END,to_jsonb(NEW));
 RETURN NEW;
END $$;
CREATE TRIGGER audit_slot_configuration AFTER INSERT OR UPDATE ON clinic_slot_configuration
 FOR EACH ROW EXECUTE FUNCTION audit_clinic_slot_configuration();
CREATE TRIGGER no_delete_slot_configuration BEFORE DELETE ON clinic_slot_configuration
 FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_truncate_slot_configuration BEFORE TRUNCATE ON clinic_slot_configuration
 FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();
ALTER TABLE appointment ADD COLUMN reservation_version BIGINT NOT NULL DEFAULT 0;
CREATE TABLE appointment_reservation_audit (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(), clinic_id UUID NOT NULL REFERENCES clinic(id),
 appointment_id UUID NOT NULL REFERENCES appointment(id), actor_id UUID REFERENCES app_user(id),
 changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, before_state JSONB NOT NULL, after_state JSONB NOT NULL
);
CREATE FUNCTION audit_appointment_reservation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF (NEW.appointment_date,NEW.start_time,NEW.end_time,NEW.doctor_id,NEW.status)
 IS DISTINCT FROM (OLD.appointment_date,OLD.start_time,OLD.end_time,OLD.doctor_id,OLD.status) THEN
  NEW.reservation_version := OLD.reservation_version+1;
  INSERT INTO appointment_reservation_audit(clinic_id,appointment_id,actor_id,before_state,after_state)
  VALUES(NEW.clinic_id,NEW.id,NEW.updated_by,to_jsonb(OLD),to_jsonb(NEW));
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER audit_appointment_reservation BEFORE UPDATE ON appointment
 FOR EACH ROW EXECUTE FUNCTION audit_appointment_reservation();
CREATE TRIGGER immutable_reservation_audit BEFORE UPDATE OR DELETE ON appointment_reservation_audit
 FOR EACH ROW EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE TRIGGER no_truncate_reservation_audit BEFORE TRUNCATE ON appointment_reservation_audit
 FOR EACH STATEMENT EXECUTE FUNCTION protect_clinic_schedule_history();
CREATE INDEX appointment_availability_day ON appointment(clinic_id,doctor_id,appointment_date,start_time,end_time)
 WHERE status NOT IN ('CANCELLED','RESCHEDULED','NO_SHOW');
