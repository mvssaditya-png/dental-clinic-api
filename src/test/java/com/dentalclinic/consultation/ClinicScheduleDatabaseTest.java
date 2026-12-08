package com.dentalclinic.consultation;
import com.dentalclinic.clinic.scheduling.*;
import static com.dentalclinic.clinic.scheduling.ScheduleContracts.*;
import com.dentalclinic.casesheet.service.EntryException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
@EnabledIfEnvironmentVariable(named="CONSULTATION_LIFECYCLE_TEST_DATABASE",matches="true")
class ClinicScheduleDatabaseTest extends ConsultationLifecycleDatabaseTest {
 @Autowired ClinicScheduleService schedules; @Autowired ClinicScheduleController scheduleController;
 @Autowired org.springframework.web.context.WebApplicationContext web;
 @Autowired tools.jackson.databind.ObjectMapper mapper;
 WeeklyInput sessions(int count){return new WeeklyInput(Arrays.stream(DayOfWeek.values()).map(d->new Day(d,true,java.util.stream.IntStream.range(0,count).mapToObj(i->new Session(LocalTime.of(i*2,0),LocalTime.of(i*2+1,0))).toList())).toList());}
 @Test void httpReadsAndForgedInvalidSchedules()throws Exception{
  login("ROLE_ADMIN","CLINIC_SETTINGS_VIEW","CLINIC_SETTINGS_MANAGE");var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(web).build();
  var base="/api/clinics/"+clinic+"/operating-configuration";
  assertEquals(200,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base+"/weekly")).andReturn().getResponse().getStatus());
  assertEquals(200,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base+"/closures").param("page","0").param("size","20")).andReturn().getResponse().getStatus());
  for(var invalid:List.of(sessions(6),new WeeklyInput(Arrays.stream(DayOfWeek.values()).map(d->new Day(d,true,List.of(session("10:00","09:00")))).toList()),new WeeklyInput(Arrays.stream(DayOfWeek.values()).map(d->new Day(d,true,List.of(session("10:00","10:00")))).toList()))){
   assertEquals(400,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base+"/weekly").header("If-Match","\"0\"").contentType("application/json").content(mapper.writeValueAsString(invalid))).andReturn().getResponse().getStatus());
   assertFalse(schedules.get(clinic).configured());
  }
  assertEquals(200,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base+"/weekly").header("If-Match","\"0\"").contentType("application/json").content(mapper.writeValueAsString(sessions(5)))).andReturn().getResponse().getStatus());
 }
 @Test void legacySixSessionsRemainReadableAndUnchangedWhileOtherDaysChange(){
  var legacy=sessions(6);jdbc.update("insert into clinic_weekly_schedule(clinic_id,version,days,created_by,updated_by) values (?,1,?::jsonb,?,?)",clinic,mapper.writeValueAsString(legacy.days()),user,user);
  assertEquals(6,schedules.get(clinic).days().get(0).sessions().size());
  var days=new ArrayList<>(legacy.days());days.set(0,new Day(DayOfWeek.MONDAY,false,List.of()));
  assertEquals(2,schedules.save(clinic,"\"1\"",new WeeklyInput(days)).version());
  var changed=new ArrayList<>(days.get(1).sessions());changed.set(0,session("00:15","01:00"));days.set(1,new Day(DayOfWeek.TUESDAY,true,changed));
  assertEquals(400,assertThrows(EntryException.class,()->schedules.save(clinic,"\"2\"",new WeeklyInput(days))).status);
  assertEquals(6,schedules.get(clinic).days().get(1).sessions().size());
 }
 Session session(String a,String b){return new Session(LocalTime.parse(a),LocalTime.parse(b));}
 WeeklyInput week(){return new WeeklyInput(Arrays.stream(DayOfWeek.values()).map(d->new Day(d,true,List.of(session("09:00","12:00"),session("12:00","13:00"),session("16:00","20:00")))).toList());}
 ClosureInput closure(boolean full){return new ClosureInput(UUID.randomUUID(),LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(20),"Training",full,full?null:LocalTime.of(10,0),full?null:LocalTime.of(11,0));}
 @Test void noDefaultsAndAllSevenDays(){assertFalse(schedules.get(clinic).configured());assertEquals(0,schedules.get(clinic).version());assertEquals(0,schedules.list(clinic,null,null,0,20).totalElements());var w=schedules.save(clinic,"\"0\"",week());assertEquals(7,w.days().size());assertTrue(w.days().stream().allMatch(Day::open));assertEquals(DayOfWeek.SUNDAY,w.days().get(6).day());assertEquals(3,w.days().get(5).sessions().size());}
 @Test void arbitraryClosuresAndDifferentTimes(){var days=new ArrayList<>(week().days());days.set(0,new Day(DayOfWeek.MONDAY,false,List.of()));days.set(2,new Day(DayOfWeek.WEDNESDAY,false,List.of()));days.set(6,new Day(DayOfWeek.SUNDAY,true,List.of(session("11:00","17:00"))));var w=schedules.save(clinic,"\"0\"",new WeeklyInput(days));assertFalse(w.days().get(0).open());assertFalse(w.days().get(2).open());assertEquals(LocalTime.of(11,0),w.days().get(6).sessions().get(0).start());}
 @Test void invalidWeeksNeverPersist(){for(List<Session> slots:List.of(List.of(session("12:00","09:00")),List.of(session("09:00","12:00"),session("11:00","13:00")),List.of(session("09:00","12:00"),session("09:00","12:00")),List.<Session>of())){var d=new ArrayList<>(week().days());d.set(0,new Day(DayOfWeek.MONDAY,true,slots));assertThrows(EntryException.class,()->schedules.save(clinic,"\"0\"",new WeeklyInput(d)));}assertFalse(schedules.get(clinic).configured());}
 @Test void incompleteClosedAndDuplicateDays(){var d=new ArrayList<>(week().days());d.remove(0);assertThrows(EntryException.class,()->ScheduleValidation.weekly(new WeeklyInput(d)));d.add(d.get(0));assertThrows(EntryException.class,()->ScheduleValidation.weekly(new WeeklyInput(d)));d.clear();d.addAll(week().days());d.set(0,new Day(DayOfWeek.MONDAY,false,List.of(session("09:00","10:00"))));assertThrows(EntryException.class,()->ScheduleValidation.weekly(new WeeklyInput(d)));}
 @Test void versionPreconditions(){assertEquals(428,assertThrows(EntryException.class,()->schedules.save(clinic,null,week())).status);assertEquals(400,assertThrows(EntryException.class,()->schedules.save(clinic,"0",week())).status);schedules.save(clinic,"\"0\"",week());assertEquals(412,assertThrows(EntryException.class,()->schedules.save(clinic,"\"0\"",week())).status);assertEquals(2,schedules.save(clinic,"\"1\"",week()).version());}
 @Test void simultaneousFirstConfiguration()throws Exception{race(()->schedules.save(clinic,"\"0\"",week()),()->schedules.save(clinic,"\"0\"",week()),412);}
 @Test void closureOverlapAndAudit(){var input=closure(false);var first=schedules.write(clinic,null,null,input,true);assertThrows(EntryException.class,()->schedules.write(clinic,null,null,closure(true),true));assertThrows(EntryException.class,()->schedules.write(clinic,null,null,closure(false),true));var adjacent=new ClosureInput(UUID.randomUUID(),input.date(),"Adjacent",false,LocalTime.of(11,0),LocalTime.of(12,0));schedules.write(clinic,null,null,adjacent,true);assertEquals(2,schedules.list(clinic,input.date(),input.date(),0,1).totalPages());schedules.remove(clinic,first.id(),"\"1\"");assertTrue(schedules.getClosure(clinic,first.id()).removed());assertEquals(1,schedules.list(clinic,null,null,0,20).totalElements());assertThrows(Exception.class,()->jdbc.update("delete from clinic_schedule_audit where clinic_id=?",clinic));}
 @Test void closureUpdateAndPastProtection(){var c=schedules.write(clinic,null,null,closure(true),true);var change=new ClosureInput(c.id(),c.date().plusDays(1),"Changed",true,null,null);assertEquals(2,schedules.write(clinic,c.id(),"\"1\"",change,false).version());assertEquals(412,assertThrows(EntryException.class,()->schedules.remove(clinic,c.id(),"\"1\"")).status);assertThrows(EntryException.class,()->schedules.write(clinic,null,null,new ClosureInput(UUID.randomUUID(),LocalDate.now().minusDays(1),"Past",true,null,null),true));}
 @Test void closuresIndependentOfWeeklyDays(){var days=Arrays.stream(DayOfWeek.values()).map(d->new Day(d,false,List.<Session>of())).toList();schedules.save(clinic,"\"0\"",new WeeklyInput(days));var sunday=LocalDate.now().plusWeeks(3).with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));schedules.write(clinic,null,null,new ClosureInput(UUID.randomUUID(),sunday,"Sunday exception",true,null,null),true);schedules.write(clinic,null,null,new ClosureInput(UUID.randomUUID(),sunday.plusDays(1),"Monday exception",true,null,null),true);assertEquals(2,schedules.list(clinic,null,null,0,20).totalElements());assertTrue(schedules.get(clinic).days().stream().noneMatch(Day::open));}
 @Test void permissionsAndIsolation(){login("APPOINTMENT_VIEW");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.get(clinic));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.save(clinic,"\"0\"",week()));login("ROLE_ADMIN","CLINIC_SETTINGS_VIEW","CLINIC_SETTINGS_MANAGE");assertTrue(scheduleController.save(clinic,"\"0\"",week()).configured());assertEquals(404,assertThrows(EntryException.class,()->schedules.get(UUID.randomUUID())).status);login();assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.get(clinic));}
 @Test void rollbackAndAppointmentsUnchanged(){var before=jdbc.queryForMap("select * from appointment where id=?",appointment);assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{schedules.save(clinic,"\"0\"",week());throw new IllegalStateException();}));assertFalse(schedules.get(clinic).configured());assertEquals(0,jdbc.queryForObject("select count(*) from clinic_schedule_audit where clinic_id=?",Integer.class,clinic));schedules.save(clinic,"\"0\"",week());schedules.write(clinic,null,null,closure(true),true);assertEquals(before,jdbc.queryForMap("select * from appointment where id=?",appointment));}
 @Test void concurrentClosures()throws Exception{race(()->schedules.write(clinic,null,null,closure(true),true),()->schedules.write(clinic,null,null,closure(false),true),409);}
 @Test void holidayOnWorkingSundayAndClinicLocalToday(){
  schedules.save(clinic,"\"0\"",week());
  var sunday=LocalDate.now().plusWeeks(4).with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
  schedules.write(clinic,null,null,new ClosureInput(UUID.randomUUID(),sunday,"Sunday maintenance",true,null,null),true);
  assertTrue(schedules.get(clinic).days().get(6).open());
  assertEquals(1,schedules.list(clinic,sunday,sunday,0,20).totalElements());
  jdbc.update("update clinic set timezone='Pacific/Kiritimati' where id=?",clinic);
  var today=LocalDate.now(ZoneId.of("Pacific/Kiritimati"));
  assertEquals(409,assertThrows(EntryException.class,()->schedules.write(clinic,null,null,new ClosureInput(UUID.randomUUID(),today,"Today",true,null,null),true)).status);
 }

 @Test void administrativeRoleMatrixAndAllEndpoints() {
  var record=schedules.write(clinic,null,null,closure(true),true);
  for(String role:List.of("SUPER_ADMIN","ADMIN","DOCTOR","RECEPTIONIST","ATTENDER")) {
   // Even incorrectly assigned permissions cannot override the administrative role policy.
   login("ROLE_"+role,"APPOINTMENT_VIEW","CLINIC_SETTINGS_VIEW","CLINIC_SETTINGS_MANAGE");
   boolean allowed=role.equals("ADMIN")||role.equals("SUPER_ADMIN");
   if(allowed) {
    assertDoesNotThrow(()->scheduleController.get(clinic));
    assertDoesNotThrow(()->scheduleController.list(clinic,null,null,0,20));
    assertDoesNotThrow(()->scheduleController.getClosure(clinic,record.id()));
    assertEquals(404,assertThrows(EntryException.class,()->scheduleController.get(UUID.randomUUID())).status);
   } else {
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.get(clinic));
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.list(clinic,null,null,0,20));
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.getClosure(clinic,record.id()));
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.save(clinic,"\"0\"",week()));
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.create(clinic,closure(true)));
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.update(clinic,record.id(),"\"1\"",closure(true)));
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.remove(clinic,record.id(),"\"1\""));
   }
  }
  login("ROLE_ADMIN","CLINIC_SETTINGS_VIEW");
  assertDoesNotThrow(()->scheduleController.get(clinic));
  assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.save(clinic,"\"0\"",week()));
  login("ROLE_ADMIN","CLINIC_SETTINGS_MANAGE");
  assertThrows(org.springframework.security.access.AccessDeniedException.class,()->scheduleController.get(clinic));
 }
 @Test void seededSettingsGrantsAndSchedulingPermissions() {
  for(String role:List.of("SUPER_ADMIN","ADMIN","DOCTOR","RECEPTIONIST","ATTENDER")) {
   int count=jdbc.queryForObject("select count(*) from role_permission rp join role r on r.id=rp.role_id join permission p on p.id=rp.permission_id where r.role_code=? and p.permission_code in ('CLINIC_SETTINGS_VIEW','CLINIC_SETTINGS_MANAGE')",Integer.class,role);
   assertEquals(role.equals("ADMIN")||role.equals("SUPER_ADMIN")?2:0,count);
   assertEquals(1,jdbc.queryForObject("select count(*) from role_permission rp join role r on r.id=rp.role_id join permission p on p.id=rp.permission_id where r.role_code=? and p.permission_code='APPOINTMENT_VIEW'",Integer.class,role));
  }
 }

 @Test void forbiddenHttpReadsAndWrites() throws Exception {
  var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(web).build();
  var base="/api/clinics/"+clinic+"/operating-configuration";
  for(String role:List.of("DOCTOR","RECEPTIONIST","ATTENDER")) {
   login("ROLE_"+role,"APPOINTMENT_VIEW");
   assertEquals(403,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base+"/weekly")).andReturn().getResponse().getStatus());
   assertEquals(403,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base+"/closures")).andReturn().getResponse().getStatus());
   assertEquals(403,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base+"/weekly").contentType("application/json").content(mapper.writeValueAsString(week()))).andReturn().getResponse().getStatus());
   assertEquals(403,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(base+"/closures").contentType("application/json").content(mapper.writeValueAsString(closure(true)))).andReturn().getResponse().getStatus());
  }
 }
}
