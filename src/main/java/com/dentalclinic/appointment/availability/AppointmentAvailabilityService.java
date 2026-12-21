package com.dentalclinic.appointment.availability;

import static com.dentalclinic.appointment.availability.AvailabilityContracts.*;
import static com.dentalclinic.appointment.availability.AvailabilityIntervals.*;
import com.dentalclinic.clinic.scheduling.ScheduleContracts.*;
import com.dentalclinic.clinic.scheduling.ClinicScheduleService;
import com.dentalclinic.clinic.service.TenantClinicResolver;
import com.dentalclinic.doctor.scheduling.EffectiveDoctorHours;
import com.dentalclinic.doctor.scheduling.DoctorScheduleContracts.Mode;
import com.dentalclinic.casesheet.service.CaseSheetEntryService;
import com.dentalclinic.casesheet.service.EntryException;
import com.dentalclinic.security.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class AppointmentAvailabilityService {
    public static final Set<Integer> SLOT_INTERVALS = Set.of(5,10,15,20,30,60);
    private final JdbcTemplate jdbc;
    private final TenantClinicResolver resolver;
    private final ClinicScheduleService clinicHours;
    private final ObjectMapper mapper;
    private record Snapshot(UUID clinic, UUID doctor, ZoneId zone, int step, boolean configured,
                            boolean active, List<Session> sessions, List<Session> closures,
                            List<Session> leave, List<Session> appointments, boolean clinicOpen) {}

    public boolean has(String authority) {
        var a=SecurityContextHolder.getContext().getAuthentication();
        return a!=null && a.isAuthenticated() && a.getAuthorities().stream().anyMatch(p->authority.equals(p.getAuthority()));
    }
    public void require(String authority) { if(!has(authority)) throw new AccessDeniedException("Access denied"); }
    public UUID clinic(UUID requested) {
        var c=resolver.resolve(SecurityUtils.getCurrentUser(),requested,"Select a clinic");
        if(requested!=null&&!requested.equals(c.getId())) throw new EntryException(404,"Clinic not found");
        return c.getId();
    }
    /** Caller must be transactional; acquire before loading any mutable appointment entity. */
    public void lockClinic(UUID clinic) { jdbc.queryForObject("select id from clinic where id=? for update",UUID.class,clinic); }
    public void lockDoctors(UUID clinic, UUID... ids) {
        Arrays.stream(ids).distinct().sorted().forEach(id->{
            var found=jdbc.queryForList("select id from doctor_profile where clinic_id=? and id=? for update",UUID.class,clinic,id);
            if(found.isEmpty()) throw new EntryException(404,"Doctor not found");
        });
    }
    private void doctorScope(UUID clinic,UUID doctor) {
        var users=jdbc.queryForList("select user_id from doctor_profile where clinic_id=? and id=?",UUID.class,clinic,doctor);
        if(users.isEmpty() || has("ROLE_DOCTOR")&&!has("ROLE_ADMIN")&&!has("ROLE_SUPER_ADMIN")
                && !users.get(0).equals(SecurityUtils.getCurrentUserId())) throw new EntryException(404,"Doctor not found");
    }
    public void exclusion(UUID clinic, UUID id) {
        require("APPOINTMENT_EDIT");
        var rows=jdbc.queryForList("select doctor_id,status from appointment where clinic_id=? and id=?",clinic,id);
        if(rows.isEmpty()) throw new AvailabilityException(404,"INVALID_EXCLUSION","Appointment is not available for rescheduling");
        doctorScope(clinic,(UUID)rows.get(0).get("doctor_id"));
        if(!"SCHEDULED".equals(rows.get(0).get("status")) || Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from consultation where clinic_id=? and appointment_id=?)",Boolean.class,clinic,id)))
            throw new AvailabilityException(409,"INVALID_EXCLUSION","Only an unstarted scheduled appointment may be rescheduled");
    }
    private SlotSettings settings(UUID clinic) {
        var rows=jdbc.query("select slot_interval_minutes,version from clinic_slot_configuration where clinic_id=?",
                (r,n)->new SlotSettings(clinic,r.getInt(1),r.getLong(2)),clinic);
        return rows.isEmpty()?new SlotSettings(clinic,15,0):rows.get(0);
    }
    private void settingsPermission(boolean write) {
        if(!(has("ROLE_ADMIN")||has("ROLE_SUPER_ADMIN"))||!has("CLINIC_SETTINGS_VIEW")||write&&!has("CLINIC_SETTINGS_MANAGE"))
            throw new AccessDeniedException("Access denied");
    }
    @Transactional(readOnly=true) public SlotSettings getSettings(UUID requested) { settingsPermission(false);return settings(clinic(requested)); }
    @Transactional public SlotSettings saveSettings(UUID requested,String match,SlotInput input) {
        settingsPermission(true);long expected=CaseSheetEntryService.version(match);UUID c=clinic(requested);lockClinic(c);
        var old=settings(c);if(old.version()!=expected)throw new EntryException(412,"Slot interval changed; reload and review");
        if(input==null||input.slotIntervalMinutes()==null||!SLOT_INTERVALS.contains(input.slotIntervalMinutes()))
            throw new EntryException(400,"Slot interval must be 5, 10, 15, 20, 30 or 60 minutes");
        UUID actor=SecurityUtils.getCurrentUserId();
        if(old.version()==0)jdbc.update("insert into clinic_slot_configuration(clinic_id,slot_interval_minutes,version,created_by,updated_by) values(?,?,1,?,?)",c,input.slotIntervalMinutes(),actor,actor);
        else jdbc.update("update clinic_slot_configuration set slot_interval_minutes=?,version=version+1,updated_at=current_timestamp,updated_by=? where clinic_id=?",input.slotIntervalMinutes(),actor,c);
        return settings(c);
    }
    private Snapshot snapshot(UUID c,UUID doctor,LocalDate date,UUID exclude) {
        doctorScope(c,doctor);
        boolean active=Boolean.TRUE.equals(jdbc.queryForObject("select is_active from doctor_profile where clinic_id=? and id=?",Boolean.class,c,doctor));
        var weekly=clinicHours.get(c);ZoneId zone=ZoneId.of(weekly.timezone()==null?"Asia/Kolkata":weekly.timezone());
        var config=jdbc.queryForList("select mode,custom_days::text from doctor_weekly_schedule where clinic_id=? and doctor_id=?",c,doctor);
        Mode mode=config.isEmpty()?Mode.FOLLOW_CLINIC_HOURS:Mode.valueOf((String)config.get(0).get("mode"));
        List<Day> custom=config.isEmpty()||config.get(0).get("custom_days")==null?List.of():Arrays.asList(mapper.readValue((String)config.get(0).get("custom_days"),Day[].class));
        var effective=EffectiveDoctorHours.resolve(mode,custom,weekly);
        var sessions=effective.days().stream().filter(d->d.day()==date.getDayOfWeek()).flatMap(d->d.sessions().stream()).toList();
        boolean clinicOpen=weekly.days().stream().anyMatch(d->d.day()==date.getDayOfWeek()&&Boolean.TRUE.equals(d.open()));
        var closures=jdbc.query("select full_day,start_time,end_time from clinic_closure where clinic_id=? and closure_date=? and not removed",
                (r,n)->r.getBoolean(1)?new Session(LocalTime.MIN,LocalTime.MAX):new Session(r.getObject(2,LocalTime.class),r.getObject(3,LocalTime.class)),c,date);
        // Includes retained elapsed coverage of cancelled ongoing leave, never its released remainder.
        var leave=jdbc.query("select effective_from,effective_until from doctor_unavailability where clinic_id=? and doctor_id=? and effective_until>effective_from and effective_from<? and effective_until>?",
                (r,n)->{var a=r.getObject(1,LocalDateTime.class);var b=r.getObject(2,LocalDateTime.class);return new Session(a.toLocalDate().isBefore(date)?LocalTime.MIN:a.toLocalTime(),b.toLocalDate().isAfter(date)?LocalTime.MAX:b.toLocalTime());},c,doctor,date.plusDays(1).atStartOfDay(),date.atStartOfDay());
        var appointments=jdbc.query("select start_time,end_time from appointment where clinic_id=? and doctor_id=? and appointment_date=? and status not in ('CANCELLED','RESCHEDULED','NO_SHOW')"+(exclude==null?"":" and id<>?"),
                (r,n)->new Session(r.getObject(1,LocalTime.class),r.getObject(2,LocalTime.class)),exclude==null?new Object[]{c,doctor,date}:new Object[]{c,doctor,date,exclude});
        return new Snapshot(c,doctor,zone,settings(c).slotIntervalMinutes(),weekly.configured(),active,sessions,closures,leave,appointments,clinicOpen);
    }
    private static void duration(int duration) { if(duration<1||duration>1439)throw new AvailabilityException(400,"INVALID_DURATION","Booking duration must be 1 to 1439 whole minutes within one day"); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Result available(UUID requested,UUID doctor,LocalDate date,int duration,UUID exclude) {
        require("APPOINTMENT_VIEW");duration(duration);if(doctor==null||date==null||date.getYear()<1||date.getYear()>9998)throw new EntryException(400,"Doctor and a supported calendar date are required");
        UUID c=clinic(requested);if(exclude!=null)exclusion(c,exclude);var s=snapshot(c,doctor,date,exclude);var reasons=new ArrayList<Reason>();
        Instant now=Instant.now();
        if(!s.configured)reasons.add(Reason.SCHEDULE_NOT_CONFIGURED);
        if(!s.active)reasons.add(Reason.INACTIVE_DOCTOR);
        if(date.isBefore(LocalDate.now(s.zone)))reasons.add(Reason.PAST_DATE);
        List<Session> free=List.of();
        if(reasons.isEmpty()) {
            if(!s.clinicOpen)reasons.add(Reason.CLINIC_CLOSED);
            else if(s.sessions.isEmpty())reasons.add(Reason.DOCTOR_NOT_WORKING);
            else {
                free=subtract(s.sessions,s.closures);
                if(free.isEmpty())reasons.add(Reason.CLINIC_CLOSED);
                else {free=subtract(free,s.leave);if(free.isEmpty())reasons.add(Reason.DOCTOR_UNAVAILABLE);else free=subtract(free,s.appointments);}
            }
        }
        var slots=reasons.isEmpty()?slots(free,date,s.zone,duration,s.step,now):List.<Session>of();
        if(slots.isEmpty()&&reasons.isEmpty())reasons.add(Reason.NO_REMAINING_AVAILABILITY);
        return new Result(c,doctor,date,s.zone.getId(),duration,s.step,s.configured,s.sessions,slots,List.copyOf(reasons));
    }
    /** Internal enforcement, after clinic and doctor locks. Estimates are intentionally not inputs. */
    public void validate(UUID c,UUID doctor,LocalDate date,LocalTime start,LocalTime end,UUID exclude) {
        if(date==null||date.getYear()<1||date.getYear()>9998||start==null||end==null||!end.isAfter(start)||start.getSecond()!=0||end.getSecond()!=0||start.getNano()!=0||end.getNano()!=0)
            throw new AvailabilityException(400,"INVALID_DURATION","Use a positive same-day booking interval at whole-minute precision");
        duration((int)Duration.between(start,end).toMinutes());var s=snapshot(c,doctor,date,exclude);
        if(!s.active)fail("INACTIVE_DOCTOR","Doctor is inactive");
        if(!s.configured)fail("SCHEDULE_NOT_CONFIGURED","Clinic working hours are not configured");
        if(!unambiguous(date,start,end,s.zone))throw new AvailabilityException(400,"INVALID_LOCAL_TIME","Booking crosses an ambiguous or invalid local time");
        if(date.atTime(start).atZone(s.zone).toInstant().isBefore(Instant.now()))fail("PAST_APPOINTMENT_TIME","Appointment start time has passed");
        if((start.getHour()*60+start.getMinute())%s.step!=0)throw new AvailabilityException(400,"INVALID_SLOT_ALIGNMENT","Choose a start time aligned to the clinic slot interval");
        if(!s.clinicOpen)fail("CLINIC_CLOSED","Clinic is closed on this day");
        if(!contains(s.sessions,start,end))fail("DOCTOR_NOT_WORKING","The complete booking must fit within one effective working session");
        if(!contains(subtract(s.sessions,s.closures),start,end))fail("CLINIC_CLOSED","Booking overlaps a clinic closure");
        if(!contains(subtract(s.sessions,s.leave),start,end))fail("DOCTOR_UNAVAILABLE","Doctor is unavailable during this interval");
        if(!contains(subtract(s.sessions,s.appointments),start,end))fail("APPOINTMENT_OVERLAP","Slot is no longer available; refresh availability");
    }
    private static void fail(String code,String message) {throw new AvailabilityException(409,code,message);}
}
