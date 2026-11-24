package com.dentalclinic.performed;
import com.dentalclinic.performed.PerformedContracts.*;
import com.dentalclinic.casesheet.service.EntryException;
import com.dentalclinic.casesheet.service.CaseSheetEntryService;
import com.dentalclinic.casesheet.validation.RemovalReasonValidator;
import com.dentalclinic.clinic.service.TenantClinicResolver;
import com.dentalclinic.security.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class PerformedService {
 private final JdbcTemplate jdbc;
 private final TenantClinicResolver clinics;
 private UUID clinic(UUID requested){return clinics.resolve(SecurityUtils.getCurrentUser(),requested,"clinicId is required for platform users").getId();}
 private Map<String,Object> encounter(UUID consultation,UUID clinic,boolean lock){
  var rows=jdbc.queryForList("select id,patient_id,doctor_id,status from consultation where id=? and clinic_id=?"+(lock?" for update":""),consultation,clinic);
  if(rows.isEmpty())throw new EntryException(404,"Consultation not found");return rows.get(0);
 }
 private void active(Map<String,Object> c){if(!Set.of("STARTED","IN_PROGRESS").contains(c.get("status")))throw new EntryException(409,"Consultation is no longer active");}
 private LocalDateTime now(UUID clinic){String zone=jdbc.queryForObject("select timezone from clinic where id=?",String.class,clinic);return LocalDateTime.now(ZoneId.of(zone==null?"Asia/Kolkata":zone));}
 private void validate(Draft r,UUID clinic){
  if(r==null||r.procedureId()==null||r.anatomicalScope()==null||!Set.of("TEETH","AREA","WHOLE_MOUTH").contains(r.anatomicalScope()))throw new EntryException(400,"Select a procedure and anatomical scope");
  String site=r.anatomicalSite();
  if(!r.anatomicalScope().equals("WHOLE_MOUTH")&&(site==null||site.isBlank()||site.length()>255))throw new EntryException(400,"Specify tooth numbers or anatomical area");
  if(r.anatomicalScope().equals("TEETH")){
   Set<String> unique=new HashSet<>();for(String tooth:site.trim().split("[,\\s]+"))if(!tooth.matches("[1-4][1-8]|[5-8][1-5]")||!unique.add(tooth))throw new EntryException(400,"Use unique FDI tooth numbers separated by commas");
  }
  if(r.performedAt()!=null&&r.performedAt().isAfter(now(clinic)))throw new EntryException(400,"Performed time cannot be in the future");
  if(r.clinicalNotes()!=null&&r.clinicalNotes().length()>10000)throw new EntryException(400,"Clinical notes are too long");
 }
 private String text(String s){return s==null||s.isBlank()?null:s.trim();}
 private static final String SELECT="select p.*,concat_ws(' ',u.first_name,u.last_name) doctor_name from performed_procedure p join doctor_profile d on d.id=p.doctor_id join app_user u on u.id=d.user_id ";
 private List<Row> rows(String where,Object...args){return jdbc.query(SELECT+where,(r,n)->new Row(r.getObject("id",UUID.class),r.getObject("clinic_id",UUID.class),r.getObject("patient_id",UUID.class),r.getObject("consultation_id",UUID.class),r.getObject("procedure_id",UUID.class),r.getString("procedure_name"),r.getString("procedure_code"),r.getObject("treatment_plan_item_id",UUID.class),r.getString("anatomical_scope"),r.getString("anatomical_site"),r.getObject("performed_at",LocalDateTime.class),r.getObject("doctor_id",UUID.class),r.getString("doctor_name"),r.getString("clinical_notes"),r.getString("status"),r.getLong("version"),r.getObject("created_at",LocalDateTime.class),r.getObject("updated_at",LocalDateTime.class),r.getString("error_reason"),r.getObject("error_at",LocalDateTime.class)),args);}
 private Row row(UUID c,UUID clinic,UUID id){var list=rows("where p.id=? and p.consultation_id=? and p.clinic_id=?",id,c,clinic);if(list.isEmpty())throw new EntryException(404,"Performed procedure not found");return list.get(0);}
 @Transactional(readOnly=true) public Row get(UUID c,UUID requested,UUID id){UUID clinic=clinic(requested);encounter(c,clinic,false);return row(c,clinic,id);}
 @Transactional(readOnly=true) public Page list(UUID c,UUID requested,int page,int size){if(page<0||size<1||size>100)throw new EntryException(400,"Invalid pagination");UUID clinic=clinic(requested);encounter(c,clinic,false);long total=jdbc.queryForObject("select count(*) from performed_procedure where consultation_id=? and clinic_id=?",Long.class,c,clinic);return new Page(rows("where p.consultation_id=? and p.clinic_id=? order by p.created_at desc,p.id desc limit ? offset ?",c,clinic,size,(long)page*size),page,size,total,(int)((total+size-1)/size));}
 @Transactional public Row create(UUID c,UUID requested,Draft r){UUID clinic=clinic(requested);var e=encounter(c,clinic,true);active(e);validate(r,clinic);if(r.id()==null)throw new EntryException(400,"A stable request ID is required");
  if(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from performed_procedure where id=?)",Boolean.class,r.id())))throw new EntryException(409,"Request already recorded; check latest state");
  var doctor=jdbc.queryForList("select id from doctor_profile where id=? and clinic_id=? and is_active=true",e.get("doctor_id"),clinic);if(doctor.isEmpty())throw new EntryException(409,"Treating clinician is unavailable");
  if(r.treatmentPlanItemId()!=null){
   var plan=jdbc.queryForList("select p.id from treatment_plan p join treatment_plan_item i on i.treatment_plan_id=p.id where i.id=? and p.clinic_id=? and p.patient_id=? for update of p",r.treatmentPlanItemId(),clinic,e.get("patient_id"));
   if(plan.isEmpty()||!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from treatment_plan_item i join treatment_plan p on p.id=i.treatment_plan_id where i.id=? and i.clinic_id=? and i.procedure_id=? and i.removed_at is null and i.status<>'CANCELLED' and p.removed_at is null and p.status not in ('CANCELLED','DECLINED'))",Boolean.class,r.treatmentPlanItemId(),clinic,r.procedureId())))throw new EntryException(409,"Linked plan item is unavailable or ineligible");
  }
  var catalogue=jdbc.queryForList("select procedure_name,procedure_code from procedure_master where id=? and clinic_id=? and is_active=true for share",r.procedureId(),clinic);if(catalogue.isEmpty())throw new EntryException(400,"Active procedure is unavailable in this clinic");
  UUID actor=SecurityUtils.getCurrentUserId();var at=now(clinic);var p=catalogue.get(0);
  jdbc.update("insert into performed_procedure(id,clinic_id,patient_id,consultation_id,procedure_id,procedure_name,procedure_code,treatment_plan_item_id,anatomical_scope,anatomical_site,performed_at,doctor_id,clinical_notes,created_at,updated_at,created_by,updated_by) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",r.id(),clinic,e.get("patient_id"),c,r.procedureId(),p.get("procedure_name"),p.get("procedure_code"),r.treatmentPlanItemId(),r.anatomicalScope(),r.anatomicalScope().equals("WHOLE_MOUTH")?null:text(r.anatomicalSite()),r.performedAt(),e.get("doctor_id"),text(r.clinicalNotes()),at,at,actor,actor);return row(c,clinic,r.id());
 }
 private Row locked(UUID c,UUID clinic,UUID id,String match){long expected=CaseSheetEntryService.version(match);var r=row(c,clinic,id);if(r.version()!=expected)throw new EntryException(412,"Procedure changed; reload and review");return r;}
 @Transactional public Row update(UUID c,UUID requested,UUID id,String match,Draft r){UUID clinic=clinic(requested);var e=encounter(c,clinic,true);active(e);var old=locked(c,clinic,id,match);if(!old.status().equals("DRAFT"))throw new EntryException(409,"Only draft procedures may be edited");validate(r,clinic);if(!old.procedureId().equals(r.procedureId())||!Objects.equals(old.treatmentPlanItemId(),r.treatmentPlanItemId()))throw new EntryException(400,"Procedure identity and plan linkage cannot be replaced");
  jdbc.update("update performed_procedure set anatomical_scope=?,anatomical_site=?,performed_at=?,clinical_notes=?,version=version+1,updated_at=?,updated_by=? where id=?",r.anatomicalScope(),r.anatomicalScope().equals("WHOLE_MOUTH")?null:text(r.anatomicalSite()),r.performedAt(),text(r.clinicalNotes()),now(clinic),SecurityUtils.getCurrentUserId(),id);return row(c,clinic,id);
 }
 @Transactional public Row transition(UUID c,UUID requested,UUID id,String match,boolean error,String reason){UUID clinic=clinic(requested);var e=encounter(c,clinic,true);var old=locked(c,clinic,id,match);
  if(error){if(!old.status().equals("COMPLETED"))throw new EntryException(409,"Only completed procedures can be entered in error");if(!RemovalReasonValidator.valid(reason))throw new EntryException(400,"Provide a nonblank reason up to 1000 Unicode code points without control characters");}
  else{active(e);if(!old.status().equals("DRAFT"))throw new EntryException(409,"Only draft procedures can be completed");if(old.performedAt()==null||old.performedAt().isAfter(now(clinic)))throw new EntryException(400,"A valid actual performed date and time is required");}
  UUID actor=SecurityUtils.getCurrentUserId();var at=now(clinic);
  jdbc.update("update performed_procedure set status=?,version=version+1,updated_at=?,updated_by=?,error_reason=?,error_at=?,error_by=? where id=?",error?"ENTERED_IN_ERROR":"COMPLETED",at,actor,error?reason:null,error?at:null,error?actor:null,id);return row(c,clinic,id);
 }
}
