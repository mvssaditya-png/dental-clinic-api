-- Preserve updates to existing appointments when Hibernate includes unchanged FK columns.
-- New assignments still serialize against deactivation and require an active clinic doctor.
CREATE OR REPLACE FUNCTION require_active_assigned_doctor() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE enabled BOOLEAN;
BEGIN
 IF TG_OP='UPDATE' THEN
  IF NEW.doctor_id IS NOT DISTINCT FROM OLD.doctor_id AND NEW.clinic_id IS NOT DISTINCT FROM OLD.clinic_id THEN
   RETURN NEW;
  END IF;
 END IF;
 SELECT is_active INTO enabled FROM doctor_profile WHERE id=NEW.doctor_id AND clinic_id=NEW.clinic_id FOR UPDATE;
 IF enabled IS DISTINCT FROM true THEN RAISE EXCEPTION 'Doctor is not available for new assignments' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
