package com.dentalclinic.doctor.unavailability;

import static com.dentalclinic.doctor.unavailability.UnavailabilityContracts.*;
import com.dentalclinic.doctor.unavailability.UnavailabilityContracts.Record;
import com.dentalclinic.casesheet.service.CaseSheetEntryService;
import com.dentalclinic.casesheet.service.EntryException;
import com.dentalclinic.clinic.scheduling.ScheduleValidation;
import com.dentalclinic.clinic.service.TenantClinicResolver;
import com.dentalclinic.security.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class DoctorUnavailabilityService {
    private final JdbcTemplate jdbc;
    private final TenantClinicResolver clinics;
    private final ObjectMapper mapper;
    private record Context(UUID clinic, UUID doctor, ZoneId zone, boolean active) {
        LocalDateTime now() { return LocalDateTime.now(zone); }
    }
    private boolean has(String permission) {
        var a=SecurityContextHolder.getContext().getAuthentication();
        return a!=null && a.isAuthenticated() && a.getAuthorities().stream().anyMatch(p->permission.equals(p.getAuthority()));
    }
    private boolean admin() { return (has("ROLE_ADMIN")||has("ROLE_SUPER_ADMIN")) && has("DOCTOR_UNAVAILABILITY_VIEW"); }
    private Context context(UUID requested, UUID doctor, boolean write, boolean lock) {
        if(write ? !(admin()&&has("DOCTOR_UNAVAILABILITY_MANAGE")) : !(admin()||has("ROLE_DOCTOR")&&has("DOCTOR_UNAVAILABILITY_SELF_VIEW")))
            throw new AccessDeniedException("Access denied");
        var c=clinics.resolve(SecurityUtils.getCurrentUser(),requested,"Select a clinic");
        if(requested!=null&&!requested.equals(c.getId())) throw new EntryException(404,"Doctor not found");
        // No appointment row locks: appointment status paths may acquire doctor locks after appointment locks.
        // Clinic -> doctor -> leave/preview, matching weekly-hours and existing deactivation serialization.
        if(lock) jdbc.queryForObject("select id from clinic where id=? for update",UUID.class,c.getId());
        var rows=jdbc.query("select user_id,is_active from doctor_profile where clinic_id=? and id=?"+(lock?" for update":""),
                (r,n)->new Object[]{r.getObject("user_id",UUID.class),r.getBoolean("is_active")},c.getId(),doctor);
        if(rows.isEmpty()||!admin()&&!SecurityUtils.getCurrentUserId().equals(rows.get(0)[0])) throw new EntryException(404,"Doctor not found");
        String zone=jdbc.queryForObject("select coalesce(timezone,'Asia/Kolkata') from clinic where id=?",String.class,c.getId());
        return new Context(c.getId(),doctor,ZoneId.of(zone),(boolean)rows.get(0)[1]);
    }
    private RowMapper<Record> mapping(Context c) {
        LocalDateTime now=c.now();
        return (r,n)->{
            var from=r.getObject("effective_from",LocalDateTime.class);
            var until=r.getObject("effective_until",LocalDateTime.class);
            var cancelled=r.getObject("cancelled_at",OffsetDateTime.class);
            return new Record(r.getObject("id",UUID.class),c.clinic(),c.doctor(),Type.valueOf(r.getString("type")),
                    r.getObject("start_date",LocalDate.class),r.getObject("end_date",LocalDate.class),
                    r.getObject("start_time",LocalTime.class),r.getObject("end_time",LocalTime.class),r.getString("reason"),
                    Status.valueOf(r.getString("status")),r.getLong("version"),r.getObject("created_by",UUID.class),
                    r.getObject("created_at",OffsetDateTime.class).toInstant(),r.getObject("updated_by",UUID.class),
                    r.getObject("updated_at",OffsetDateTime.class).toInstant(),r.getString("cancellation_reason"),
                    r.getObject("cancelled_by",UUID.class),cancelled==null?null:cancelled.toInstant(),from,until,
                    !now.isBefore(until)?"PAST":now.isBefore(from)?"UPCOMING":"ONGOING",c.zone().getId());
        };
    }
    private Record read(Context c,UUID id) {
        var rows=jdbc.query("select * from doctor_unavailability where clinic_id=? and doctor_id=? and id=?",mapping(c),c.clinic(),c.doctor(),id);
        if(rows.isEmpty()) throw new EntryException(404,"Unavailability not found");
        return rows.get(0);
    }
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Page list(UUID clinic,UUID doctor,LocalDate from,LocalDate to,Status status,int page,int size) {
        var c=context(clinic,doctor,false,false);
        if(page<0||size<1||size>100||from!=null&&to!=null&&from.isAfter(to)) throw new EntryException(400,"Invalid date range or pagination");
        String where=" where clinic_id=? and doctor_id=?";
        List<Object> args=new ArrayList<>(List.of(c.clinic(),doctor));
        if(from!=null){where+=" and end_date>=?";args.add(from);}
        if(to!=null){where+=" and start_date<=?";args.add(to);}
        if(status!=null){where+=" and status=?";args.add(status.name());}
        long total=jdbc.queryForObject("select count(*) from doctor_unavailability"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        return new Page(jdbc.query("select * from doctor_unavailability"+where+" order by start_date desc,id desc limit ? offset ?",mapping(c),args.toArray()),page,size,total,(int)((total+size-1)/size));
    }
    @Transactional(readOnly=true)
    public Record get(UUID clinic,UUID doctor,UUID id) { return read(context(clinic,doctor,false,false),id); }
    private String reason(String value) {
        if(value==null||value.isBlank()||value.length()>2000||value.chars().anyMatch(ch->Character.isISOControl(ch)&&ch!='\n'&&ch!='\r'&&ch!='\t'))
            throw new EntryException(400,"A reason of at most 2000 characters is required");
        return value.trim();
    }
    private Proposal validate(Context c, Proposal p) {
        if(!c.active()) throw new EntryException(409,"Doctor is inactive");
        if(p==null||p.type()==null||p.startDate()==null||p.endDate()==null||p.startDate().isAfter(p.endDate())) throw new EntryException(400,"Invalid leave dates");
        if(p.startDate().isBefore(c.now().toLocalDate())) throw new EntryException(400,"Leave cannot start in the past");
        if(p.type()!=Type.MULTI_DAY&&!p.startDate().equals(p.endDate())||p.type()==Type.MULTI_DAY&&!p.startDate().isBefore(p.endDate())) throw new EntryException(400,"Dates do not match the leave type");
        if(p.type()==Type.PARTIAL_DAY) {
            ScheduleValidation.range(p.startTime(),p.endTime());
            if(p.startDate().atTime(p.startTime()).isBefore(c.now())) throw new EntryException(400,"Partial-day leave cannot start in the past");
        } else if(p.startTime()!=null||p.endTime()!=null) throw new EntryException(400,"Full-day leave cannot contain times");
        return new Proposal(p.type(),p.startDate(),p.endDate(),p.startTime(),p.endTime(),reason(p.reason()));
    }
    private LocalDateTime begin(Proposal p) { return p.startDate().atTime(p.type()==Type.PARTIAL_DAY?p.startTime():LocalTime.MIDNIGHT); }
    private LocalDateTime end(Proposal p) { return p.type()==Type.PARTIAL_DAY?p.endDate().atTime(p.endTime()):p.endDate().plusDays(1).atStartOfDay(); }
    private void editable(Record old,Context c,long version,boolean cancel) {
        if(old.version()!=version) throw new EntryException(412,"Unavailability changed; reload and review");
        if(old.status()!=Status.ACTIVE) throw new EntryException(409,"Unavailability is already cancelled");
        if(!c.now().isBefore(old.effectiveUntil())) throw new EntryException(409,"Past unavailability is read-only");
        if(!cancel&&!c.now().isBefore(old.effectiveFrom())) throw new EntryException(409,"Ongoing unavailability cannot be edited; cancel its remaining time instead");
    }
    private void overlap(Context c,UUID id,Proposal p) {
        boolean exists=Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from doctor_unavailability where clinic_id=? and doctor_id=? and status='ACTIVE' and (?::uuid is null or id<>?) and effective_from<? and effective_until>?)",Boolean.class,c.clinic(),c.doctor(),id,id,end(p),begin(p)));
        if(exists) throw new EntryException(409,"Overlapping doctor unavailability");
    }
    private List<Visit> impact(Context c,Proposal p) {
        // Existing terminal/nonblocking statuses plus COMPLETED; expired slots are historical.
        return jdbc.query("select id,appointment_number,appointment_date,start_time,end_time,status from appointment where clinic_id=? and doctor_id=? and status not in ('COMPLETED','CANCELLED','NO_SHOW','RESCHEDULED') and appointment_date+start_time<? and appointment_date+end_time>? and appointment_date+end_time>? order by appointment_date,start_time,id",
                (r,n)->new Visit(r.getObject("id",UUID.class),r.getString("appointment_number"),r.getObject("appointment_date",LocalDate.class),r.getObject("start_time",LocalTime.class),r.getObject("end_time",LocalTime.class),r.getString("status")),c.clinic(),c.doctor(),end(p),begin(p),c.now());
    }
    @Transactional
    public Preview preview(UUID clinic,UUID doctor,PreviewRequest request) {
        var c=context(clinic,doctor,true,true);
        if(!has("APPOINTMENT_VIEW")) throw new AccessDeniedException("Appointment viewing permission is required");
        if(request==null) throw new EntryException(400,"Proposed leave is required");
        var p=validate(c,request.proposal());
        if(request.recordId()!=null) {
            if(request.version()==null) throw new EntryException(400,"Current version is required");
            editable(read(c,request.recordId()),c,request.version(),false);
        } else if(request.version()!=null) throw new EntryException(400,"New leave has no version");
        overlap(c,request.recordId(),p);
        var visits=impact(c,p);UUID id=UUID.randomUUID();Instant expiry=Instant.now().plusSeconds(900);
        jdbc.update("insert into doctor_unavailability_preview(id,clinic_id,doctor_id,actor_id,record_id,version,proposal,appointments,expires_at) values(?,?,?,?,?,?,?::jsonb,?::jsonb,?)",
                id,c.clinic(),doctor,SecurityUtils.getCurrentUserId(),request.recordId(),request.version(),mapper.writeValueAsString(p),mapper.writeValueAsString(visits),OffsetDateTime.ofInstant(expiry,ZoneOffset.UTC));
        return new Preview(id,expiry,visits,!visits.isEmpty());
    }
    private List<Visit> acknowledge(Context c,UUID id,Long version,Save save,Proposal p) {
        var visits=impact(c,p);
        if(!visits.isEmpty()&&!has("APPOINTMENT_VIEW")) throw new AccessDeniedException("Appointment viewing permission is required to review impact");
        if(save.previewId()==null) {
            if(!visits.isEmpty()) throw new EntryException(409,"Appointment impact requires a current preview and explicit acknowledgement");
            return visits;
        }
        var rows=jdbc.queryForList("select * from doctor_unavailability_preview where id=? and clinic_id=? and doctor_id=? and actor_id=? for update",save.previewId(),c.clinic(),c.doctor(),SecurityUtils.getCurrentUserId());
        if(rows.isEmpty()) throw new EntryException(409,"Impact preview is stale; refresh and review");
        var row=rows.get(0);
        boolean same=Objects.equals(id,row.get("record_id"))&&Objects.equals(version,row.get("version"))
                &&mapper.readTree(row.get("proposal").toString()).equals(mapper.valueToTree(p))
                &&mapper.readTree(row.get("appointments").toString()).equals(mapper.valueToTree(visits));
        Instant expiry=((java.sql.Timestamp)row.get("expires_at")).toInstant();
        if(!same||(boolean)row.get("consumed")||!Instant.now().isBefore(expiry)) throw new EntryException(409,"Impact preview is stale; refresh and review");
        if(!visits.isEmpty()&&!save.acknowledgeImpact()) throw new EntryException(409,"Explicit appointment impact acknowledgement is required");
        jdbc.update("update doctor_unavailability_preview set consumed=true where id=?",save.previewId());
        return visits;
    }
    @Transactional
    public Record save(UUID clinic,UUID doctor,UUID id,String match,Save input) {
        var c=context(clinic,doctor,true,true);
        Long version=id==null?null:CaseSheetEntryService.version(match);
        if(id!=null) editable(read(c,id),c,version,false);
        if(input==null) throw new EntryException(400,"Proposed leave is required");
        var p=validate(c,input.proposal());overlap(c,id,p);
        var visits=acknowledge(c,id,version,input,p);
        var actor=SecurityUtils.getCurrentUserId();var now=OffsetDateTime.now(ZoneOffset.UTC);
        var effectiveFrom=begin(p).isBefore(c.now())?c.now():begin(p);
        if(id==null) {
            id=UUID.randomUUID();
            jdbc.update("insert into doctor_unavailability(id,clinic_id,doctor_id,type,start_date,end_date,start_time,end_time,reason,status,version,effective_from,effective_until,created_by,created_at,updated_by,updated_at) values(?,?,?,?,?,?,?,?,?,'ACTIVE',1,?,?,?,?,?,?)",
                    id,c.clinic(),doctor,p.type().name(),p.startDate(),p.endDate(),p.startTime(),p.endTime(),p.reason(),effectiveFrom,end(p),actor,now,actor,now);
        } else jdbc.update("update doctor_unavailability set type=?,start_date=?,end_date=?,start_time=?,end_time=?,reason=?,version=version+1,effective_from=?,effective_until=?,updated_by=?,updated_at=? where id=? and clinic_id=? and doctor_id=?",
                p.type().name(),p.startDate(),p.endDate(),p.startTime(),p.endTime(),p.reason(),effectiveFrom,end(p),actor,now,id,c.clinic(),doctor);
        if(!visits.isEmpty()) jdbc.update("insert into doctor_unavailability_audit(record_id,clinic_id,doctor_id,actor_id,event,version,reason,after_state,appointment_impact) select id,clinic_id,doctor_id,updated_by,'IMPACT_ACKNOWLEDGED',version,reason,to_jsonb(u),?::jsonb from doctor_unavailability u where id=?",mapper.writeValueAsString(visits),id);
        return read(c,id);
    }
    @Transactional
    public Record cancel(UUID clinic,UUID doctor,UUID id,String match,Cancel input) {
        var c=context(clinic,doctor,true,true);long version=CaseSheetEntryService.version(match);
        var old=read(c,id);editable(old,c,version,true);
        String why=reason(input==null?null:input.reason());
        var until=c.now().isBefore(old.effectiveFrom())?old.effectiveFrom():c.now();
        jdbc.update("update doctor_unavailability set status='CANCELLED',version=version+1,effective_until=?,cancellation_reason=?,cancelled_by=?,cancelled_at=?,updated_by=?,updated_at=? where id=? and clinic_id=? and doctor_id=?",
                until,why,SecurityUtils.getCurrentUserId(),OffsetDateTime.now(ZoneOffset.UTC),SecurityUtils.getCurrentUserId(),OffsetDateTime.now(ZoneOffset.UTC),id,c.clinic(),doctor);
        return read(c,id);
    }
}
