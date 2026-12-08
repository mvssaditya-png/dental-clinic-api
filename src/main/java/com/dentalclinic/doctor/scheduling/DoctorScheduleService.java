package com.dentalclinic.doctor.scheduling;

import static com.dentalclinic.doctor.scheduling.DoctorScheduleContracts.*;
import com.dentalclinic.casesheet.service.CaseSheetEntryService;
import com.dentalclinic.casesheet.service.EntryException;
import com.dentalclinic.clinic.scheduling.ClinicScheduleService;
import com.dentalclinic.clinic.scheduling.ScheduleContracts.*;
import com.dentalclinic.clinic.scheduling.ScheduleValidation;
import com.dentalclinic.clinic.service.TenantClinicResolver;
import com.dentalclinic.security.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DoctorScheduleService {
    private final JdbcTemplate jdbc;
    private final TenantClinicResolver clinics;
    private final ClinicScheduleService clinicHours;
    private final ObjectMapper mapper;

    private record Doctor(UUID id, UUID clinicId, UUID userId, String name, boolean active) {}
    private record Stored(Mode mode, List<Day> customDays, long version) {}

    private boolean has(String authority) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> authority.equals(a.getAuthority()));
    }
    private boolean adminView() {
        return (has("ROLE_ADMIN") || has("ROLE_SUPER_ADMIN")) && has("DOCTOR_SCHEDULE_VIEW");
    }
    private boolean canManage() { return adminView() && has("DOCTOR_SCHEDULE_MANAGE"); }
    private void requirePermission(boolean write) {
        if (write ? !canManage() : !(adminView() || has("ROLE_DOCTOR") && has("DOCTOR_SCHEDULE_SELF_VIEW")))
            throw new AccessDeniedException("Access denied");
    }
    private Doctor doctor(UUID requestedClinic, UUID doctorId, boolean lock) {
        var clinic = clinics.resolve(SecurityUtils.getCurrentUser(), requestedClinic, "Select a clinic");
        if (requestedClinic != null && !requestedClinic.equals(clinic.getId()))
            throw new EntryException(404, "Doctor not found");
        // Clinic -> doctor -> schedule. Shared clinic lock order serializes clinic schedule writes.
        if (lock) jdbc.queryForObject("select id from clinic where id=? for update", UUID.class, clinic.getId());
        var rows = jdbc.query("select d.id,d.clinic_id,d.user_id,d.is_active,concat_ws(' ',u.first_name,u.last_name) as name "
                        + "from doctor_profile d join app_user u on u.id=d.user_id where d.clinic_id=? and d.id=?"
                        + (lock ? " for update of d" : ""),
                (r,n) -> new Doctor(r.getObject("id",UUID.class),r.getObject("clinic_id",UUID.class),
                        r.getObject("user_id",UUID.class),r.getString("name"),r.getBoolean("is_active")), clinic.getId(),doctorId);
        if (rows.isEmpty()) throw new EntryException(404, "Doctor not found");
        var doctor = rows.get(0);
        if (!adminView() && !doctor.userId().equals(SecurityUtils.getCurrentUserId()))
            throw new EntryException(404, "Doctor not found");
        return doctor;
    }
    private Stored stored(Doctor doctor) {
        var rows = jdbc.query("select mode,custom_days::text,version from doctor_weekly_schedule where clinic_id=? and doctor_id=?",
                (r,n) -> new Stored(Mode.valueOf(r.getString("mode")),r.getString("custom_days") == null ? List.of()
                        : Arrays.asList(mapper.readValue(r.getString("custom_days"),Day[].class)),r.getLong("version")),
                doctor.clinicId(),doctor.id());
        return rows.isEmpty() ? new Stored(Mode.FOLLOW_CLINIC_HOURS,List.of(),0) : rows.get(0);
    }
    private Schedule response(Doctor doctor, Stored stored) {
        var clinic = clinicHours.get(doctor.clinicId());
        return new Schedule(doctor.id(),doctor.clinicId(),doctor.name(),doctor.active(),stored.mode(),
                stored.version()>0,!stored.customDays().isEmpty(),stored.customDays(),clinic.configured(),clinic.version(),
                clinic.timezone(),EffectiveDoctorHours.resolve(stored.mode(),stored.customDays(),clinic),stored.version(),true,canManage());
    }
    /** One repeatable snapshot for doctor configuration and the clinic version used in the result. */
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Schedule get(UUID clinicId, UUID doctorId) {
        requirePermission(false);
        var doctor = doctor(clinicId,doctorId,false);
        return response(doctor,stored(doctor));
    }
    @Transactional
    public Schedule save(UUID clinicId, UUID doctorId, String match, Input input) {
        requirePermission(true);
        long expected = CaseSheetEntryService.version(match);
        var doctor = doctor(clinicId,doctorId,true);
        var old = stored(doctor);
        if (expected != old.version()) throw new EntryException(412,"Doctor working hours changed; reload and review");
        if (input == null || input.mode() == null) throw new EntryException(400,"Schedule mode is required");
        List<Day> custom;
        if (input.mode() == Mode.CUSTOM_HOURS) {
            // Switching back requires explicit submission and validation of all seven saved/draft days.
            custom = ScheduleValidation.weekly(new WeeklyInput(input.customDays()));
        } else {
            if (input.customDays() != null) throw new EntryException(400,"Omit customDays when following clinic hours; stored custom hours are preserved");
            custom = old.customDays();
        }
        String json = custom.isEmpty() ? null : mapper.writeValueAsString(custom);
        UUID actor = SecurityUtils.getCurrentUserId();
        if (old.version() == 0) {
            jdbc.update("insert into doctor_weekly_schedule(doctor_id,clinic_id,mode,custom_days,version,created_by,updated_by) values (?,?,?,?::jsonb,1,?,?)",
                    doctor.id(),doctor.clinicId(),input.mode().name(),json,actor,actor);
        } else {
            jdbc.update("update doctor_weekly_schedule set mode=?,custom_days=?::jsonb,version=version+1,updated_at=CURRENT_TIMESTAMP,updated_by=? where doctor_id=? and clinic_id=?",
                    input.mode().name(),json,actor,doctor.id(),doctor.clinicId());
        }
        return response(doctor,stored(doctor));
    }
}
