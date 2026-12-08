package com.dentalclinic.consultation;

import com.dentalclinic.doctor.scheduling.*;
import static com.dentalclinic.doctor.scheduling.DoctorScheduleContracts.*;
import com.dentalclinic.clinic.scheduling.*;
import static com.dentalclinic.clinic.scheduling.ScheduleContracts.*;
import com.dentalclinic.casesheet.service.EntryException;
import com.dentalclinic.user.entity.AppUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CONSULTATION_LIFECYCLE_TEST_DATABASE",matches="true")
class DoctorScheduleDatabaseTest extends ConsultationLifecycleDatabaseTest {
    @Autowired DoctorScheduleService hours;
    @Autowired DoctorScheduleController endpoint;
    @Autowired ClinicScheduleService clinicHours;
    @Autowired org.springframework.web.context.WebApplicationContext web;
    @Autowired tools.jackson.databind.ObjectMapper mapper;
    @Autowired com.dentalclinic.doctor.service.DoctorService doctors;

    void admin() { login("ROLE_ADMIN","DOCTOR_SCHEDULE_VIEW","DOCTOR_SCHEDULE_MANAGE"); }
    Session slot(String start,String end) { return new Session(LocalTime.parse(start),LocalTime.parse(end)); }
    List<Day> week(Session... sessions) { return Arrays.stream(DayOfWeek.values()).map(d->new Day(d,sessions.length>0,List.of(sessions))).toList(); }
    Input custom(List<Day> days) { return new Input(Mode.CUSTOM_HOURS,days); }
    Schedule save(String version,List<Day> days) { admin();return hours.save(clinic,doctor,version,custom(days)); }
    Schedule follow(String version) { admin();return hours.save(clinic,doctor,version,new Input(Mode.FOLLOW_CLINIC_HOURS,null)); }
    void clinicWeek(Session... sessions) { clinicHours.save(clinic,"\"0\"",new WeeklyInput(week(sessions))); }
    long audits() {return jdbc.queryForObject("select count(*) from doctor_schedule_audit where doctor_id=?",Long.class,doctor);}

    @Test void defaultIsInheritedWithoutCreatingConfiguration() {
        admin();var result=hours.get(clinic,doctor);
        assertEquals(Mode.FOLLOW_CLINIC_HOURS,result.mode());assertEquals(0,result.version());
        assertFalse(result.configurationSaved());assertFalse(result.customConfigured());
        assertFalse(result.effective().configured());assertTrue(result.effective().days().isEmpty());assertEquals(0,audits());
        assertEquals(0,jdbc.queryForObject("select count(*) from doctor_weekly_schedule where doctor_id=?",Integer.class,doctor));
    }
    @Test void newlyInsertedDoctorAlsoInheritsWithoutInitialization() {
        UUID other=UUID.randomUUID(),owner=UUID.randomUUID();
        jdbc.update("insert into app_user(id,clinic_id,first_name) values (?,?,'New')",owner,clinic);
        jdbc.update("insert into doctor_profile(id,clinic_id,user_id) values (?,?,?)",other,clinic,owner);
        admin();clinicWeek(slot("09:07","17:23"));var result=hours.get(clinic,other);
        assertEquals(0,result.version());assertEquals(slot("09:07","17:23"),result.effective().days().get(6).sessions().get(0));
    }
    @Test void existingDoctorProvisioningNeedsNoScheduleInitialization() {
        admin();var request=new com.dentalclinic.doctor.dto.CreateDoctorRequest();
        request.setClinicId(clinic);request.setFirstName("Schedule test");
        request.setPhone("9"+String.format("%09d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),1_000_000_000L)));
        var created=doctors.createDoctor(request);
        var result=hours.get(clinic,created.getId());
        assertEquals(Mode.FOLLOW_CLINIC_HOURS,result.mode());assertEquals(0,result.version());
        assertFalse(result.configurationSaved());assertFalse(result.effective().configured());
    }
    @Test void inheritanceTracksClinicChangesWithoutDoctorWrites() {
        admin();clinicWeek(slot("09:00","17:00"));assertEquals(1,hours.get(clinic,doctor).clinicVersion());
        clinicHours.save(clinic,"\"1\"",new WeeklyInput(week(slot("10:00","14:00"))));
        var result=hours.get(clinic,doctor);assertEquals(2,result.clinicVersion());assertEquals(0,result.version());
        assertEquals(slot("10:00","14:00"),result.effective().days().get(0).sessions().get(0));assertEquals(0,audits());
    }
    @Test void customIsPreservedAndSplitAtClinicBreaks() {
        clinicWeek(slot("09:00","13:00"),slot("16:00","20:00"));
        var result=save("\"0\"",week(slot("10:00","18:00")));
        assertEquals(List.of(slot("10:00","13:00"),slot("16:00","18:00")),result.effective().days().get(0).sessions());
        assertEquals(Coverage.PARTIALLY_OUTSIDE,result.effective().coverage().get(0).coverage());
        assertEquals(List.of(slot("10:00","18:00")),result.customDays().get(0).sessions());
    }
    @Test void closedClinicAndNonOverlappingHoursAreClosed() {
        clinicWeek();var result=save("\"0\"",week(slot("18:00","20:00")));
        assertTrue(result.effective().days().stream().noneMatch(Day::open));
        assertEquals(Coverage.OUTSIDE_CLINIC_HOURS,result.effective().coverage().get(0).coverage());
        clinicHours.save(clinic,"\"1\"",new WeeklyInput(week(slot("09:00","17:00"))));
        assertTrue(hours.get(clinic,doctor).effective().days().stream().noneMatch(Day::open));
    }
    @Test void unconfiguredClinicDoesNotImplyClosedOrAlwaysAvailable() {
        var result=save("\"0\"",week(slot("09:00","17:00")));
        assertFalse(result.clinicConfigured());assertFalse(result.effective().configured());
        assertTrue(result.effective().days().isEmpty());
        assertEquals(Coverage.CLINIC_UNCONFIGURED,result.effective().coverage().get(0).coverage());
    }
    @Test void customRemainsUnchangedAfterClinicUpdate() {
        clinicWeek(slot("09:00","17:00"));var result=save("\"0\"",week(slot("10:00","16:00")));
        assertEquals(Coverage.WITHIN_CLINIC_HOURS,result.effective().coverage().get(0).coverage());
        clinicHours.save(clinic,"\"1\"",new WeeklyInput(week(slot("12:00","14:00"))));
        var latest=hours.get(clinic,doctor);assertEquals(result.customDays(),latest.customDays());assertEquals(1,latest.version());
        assertEquals(List.of(slot("12:00","14:00")),latest.effective().days().get(0).sessions());assertEquals(1,audits());
    }
    @Test void modesPreserveInactiveCustomAndRequireExplicitResubmission() {
        var days=week(slot("09:00","12:00"));save("\"0\"",days);
        var inherited=follow("\"1\"");assertEquals(days,inherited.customDays());assertTrue(inherited.customConfigured());
        assertEquals(400,assertThrows(EntryException.class,()->hours.save(clinic,doctor,"\"2\"",custom(null))).status);
        assertEquals(400,assertThrows(EntryException.class,()->hours.save(clinic,doctor,"\"2\"",new Input(Mode.FOLLOW_CLINIC_HOURS,List.of()))).status);
        assertEquals(days,save("\"2\"",days).customDays());assertEquals(3,audits());
    }
    @Test void fiveSessionsAndAdjacentArbitraryMinutesAccepted() {
        var days=week(slot("01:07","02:13"),slot("02:13","03:19"),slot("04:00","05:00"),slot("06:00","07:00"),slot("08:00","09:00"));
        assertEquals(5,save("\"0\"",days).customDays().get(0).sessions().size());
    }
    @Test void sixSessionsRejectedWithoutPersistence() {
        assertEquals(400,assertThrows(EntryException.class,()->save("\"0\"",week(slot("01:00","02:00"),slot("03:00","04:00"),slot("05:00","06:00"),slot("07:00","08:00"),slot("09:00","10:00"),slot("11:00","12:00")))).status);
        assertEquals(0,audits());assertEquals(0,hours.get(clinic,doctor).version());
    }
    @Test void invalidRangesDuplicatesAndOverlapsRejected() {
        for(var sessions:List.of(List.of(slot("10:00","09:00")),List.of(slot("10:00","10:00")),List.of(slot("23:00","01:00")),
                List.of(slot("10:00:01","11:00")),List.of(new Session(null,LocalTime.NOON)),
                List.of(slot("09:00","12:00"),slot("11:00","13:00")),List.of(slot("09:00","12:00"),slot("09:00","12:00"))))
            assertEquals(400,assertThrows(EntryException.class,()->save("\"0\"",week(sessions.toArray(Session[]::new)))).status);
        assertEquals(0,audits());
    }
    @Test void incompleteOrMalformedDaysRejected() {
        var days=new ArrayList<>(week(slot("09:00","12:00")));
        for(var invalid:List.of(List.<Day>of(),days.subList(0,6)))assertThrows(EntryException.class,()->save("\"0\"",invalid));
        days.set(0,new Day(DayOfWeek.SUNDAY,true,List.of(slot("09:00","12:00"))));assertThrows(EntryException.class,()->save("\"0\"",days));
        days.set(0,new Day(DayOfWeek.MONDAY,true,List.of()));assertThrows(EntryException.class,()->save("\"0\"",days));
        days.set(0,new Day(DayOfWeek.MONDAY,false,List.of(slot("09:00","12:00"))));assertThrows(EntryException.class,()->save("\"0\"",days));
        days.set(0,new Day(DayOfWeek.MONDAY,null,List.of()));assertThrows(EntryException.class,()->save("\"0\"",days));
        assertThrows(EntryException.class,()->hours.save(clinic,doctor,"\"0\"",new Input(null,null)));
        assertEquals(0,audits());
    }
    @Test void sundayWorkingArbitraryWeekdayClosedAndSevenDays() {
        clinicWeek(slot("00:00","23:59"));var days=new ArrayList<>(week(slot("08:00","19:00")));
        days.set(2,new Day(DayOfWeek.WEDNESDAY,false,List.of()));
        var result=save("\"0\"",days);assertFalse(result.effective().days().get(2).open());assertTrue(result.effective().days().get(6).open());
        assertTrue(save("\"1\"",week(slot("08:00","19:00"))).effective().days().stream().allMatch(Day::open));
    }
    @Test void versionPreconditionsAndConcurrentFirstInsert() throws Exception {
        admin();assertEquals(428,assertThrows(EntryException.class,()->hours.save(clinic,doctor,null,custom(week()))).status);
        for(String invalid:List.of("0","W/\"0\"","*","\"-1\"","\"0\",\"1\""))
            assertEquals(400,assertThrows(EntryException.class,()->hours.save(clinic,doctor,invalid,custom(week()))).status);
        race(()->save("\"0\"",week()),()->save("\"0\"",week(slot("09:00","12:00"))),412);
        admin();assertEquals(1,hours.get(clinic,doctor).version());assertEquals(1,audits());
    }
    @Test void concurrentSavedUpdatesCannotOverwrite() throws Exception {
        save("\"0\"",week());race(()->save("\"1\"",week(slot("09:00","12:00"))),()->save("\"1\"",week(slot("15:00","17:00"))),412);
        admin();assertEquals(2,hours.get(clinic,doctor).version());assertEquals(2,audits());
    }
    @Test void clinicAndDoctorWritesSerialize() throws Exception {
        race(()->clinicWeek(slot("09:00","12:00")),()->save("\"0\"",week(slot("10:00","18:00"))),200);
        admin();assertEquals(List.of(slot("10:00","12:00")),hours.get(clinic,doctor).effective().days().get(0).sessions());
    }
    @Test void roleMatrixRequiresPermissionsAndOwnIdentity() {
        for(String role:List.of("SUPER_ADMIN","ADMIN","DOCTOR","RECEPTIONIST","ATTENDER")) {
            login("ROLE_"+role,"DOCTOR_SCHEDULE_VIEW","DOCTOR_SCHEDULE_MANAGE","DOCTOR_SCHEDULE_SELF_VIEW");
            if(role.equals("ADMIN")||role.equals("SUPER_ADMIN")) {
                assertTrue(hours.get(clinic,doctor).canManage());
            } else if(role.equals("DOCTOR")) {
                assertFalse(hours.get(clinic,doctor).canManage());
                assertThrows(AccessDeniedException.class,()->hours.save(clinic,doctor,"\"0\"",custom(week())));
                UUID stranger=UUID.randomUUID();actor=AppUser.builder().id(stranger).clinic(actor.getClinic()).build();
                login("ROLE_DOCTOR","DOCTOR_SCHEDULE_SELF_VIEW");assertEquals(404,assertThrows(EntryException.class,()->hours.get(clinic,doctor)).status);
                actor=AppUser.builder().id(user).clinic(actor.getClinic()).build();
            } else {
                assertThrows(AccessDeniedException.class,()->hours.get(clinic,doctor));
                assertThrows(AccessDeniedException.class,()->hours.save(clinic,doctor,"\"0\"",custom(week())));
            }
        }
        login("ROLE_ADMIN");assertThrows(AccessDeniedException.class,()->hours.get(clinic,doctor));
        login("ROLE_ADMIN","DOCTOR_SCHEDULE_VIEW");assertFalse(hours.get(clinic,doctor).canManage());
        assertThrows(AccessDeniedException.class,()->hours.save(clinic,doctor,"\"0\"",custom(week())));
    }
    @Test void adminAndPlatformWritesAndIsolation() {
        admin();assertEquals(404,assertThrows(EntryException.class,()->hours.get(UUID.randomUUID(),doctor)).status);
        assertEquals(404,assertThrows(EntryException.class,()->hours.save(UUID.randomUUID(),doctor,"\"0\"",custom(week()))).status);
        follow("\"0\"");actor=AppUser.builder().id(user).build();
        login("ROLE_SUPER_ADMIN","DOCTOR_SCHEDULE_VIEW","DOCTOR_SCHEDULE_MANAGE");
        assertThrows(IllegalArgumentException.class,()->hours.get(null,doctor));
        assertEquals(2,hours.save(clinic,doctor,"\"1\"",custom(week())).version());
        UUID foreign=UUID.randomUUID();jdbc.update("insert into clinic(id,clinic_code,clinic_name) values (?,?,?)",foreign,foreign.toString(),"Other");
        assertEquals(404,assertThrows(EntryException.class,()->hours.get(foreign,doctor)).status);
    }
    @Test void auditIsAtomicImmutableAndHasActorSnapshots() {
        var tx=new TransactionTemplate(transactions);
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(t->{save("\"0\"",week());throw new IllegalStateException();}));
        assertEquals(0,audits());save("\"0\"",week());follow("\"1\"");
        assertEquals(2,audits());assertEquals(2,jdbc.queryForObject("select count(*) from doctor_schedule_audit where doctor_id=? and actor_id=? and clinic_id=?",Integer.class,doctor,user,clinic));
        assertEquals(1,jdbc.queryForObject("select count(*) from doctor_schedule_audit where doctor_id=? and before_state is null",Integer.class,doctor));
        assertThrows(RuntimeException.class,()->jdbc.update("update doctor_schedule_audit set after_state='{}' where doctor_id=?",doctor));
        assertThrows(RuntimeException.class,()->jdbc.update("delete from doctor_schedule_audit where doctor_id=?",doctor));
        assertThrows(RuntimeException.class,()->jdbc.execute("truncate doctor_schedule_audit"));
        assertThrows(RuntimeException.class,()->jdbc.update("delete from doctor_weekly_schedule where doctor_id=?",doctor));
    }
    @Test void auditInsertFailureRollsBackScheduleWrite() {
        jdbc.execute("create function reject_doctor_schedule_test() returns trigger language plpgsql as $$ begin raise exception 'test'; end $$");
        jdbc.execute("create trigger reject_doctor_schedule_test before insert on doctor_schedule_audit for each row execute function reject_doctor_schedule_test()");
        try {
            assertThrows(RuntimeException.class,()->save("\"0\"",week()));
            admin();assertEquals(0,hours.get(clinic,doctor).version());assertEquals(0,audits());
        } finally {
            jdbc.execute("drop trigger reject_doctor_schedule_test on doctor_schedule_audit");
            jdbc.execute("drop function reject_doctor_schedule_test()");
        }
    }
    @Test void clinicalAndIdentityRecordsRemainUnchangedIncludingInactiveDoctor() {
        jdbc.update("update doctor_profile set is_active=false where id=?",doctor);
        var beforeDoctor=jdbc.queryForMap("select * from doctor_profile where id=?",doctor);
        var beforeAppointment=jdbc.queryForMap("select * from appointment where id=?",appointment);
        var beforeVisit=jdbc.queryForMap("select * from consultation where id=?",consultation);
        var beforeSheet=jdbc.queryForMap("select * from case_sheet where id=?",parent);
        var result=save("\"0\"",week());assertFalse(result.doctorActive());
        assertEquals(beforeDoctor,jdbc.queryForMap("select * from doctor_profile where id=?",doctor));
        assertEquals(beforeAppointment,jdbc.queryForMap("select * from appointment where id=?",appointment));
        assertEquals(beforeVisit,jdbc.queryForMap("select * from consultation where id=?",consultation));
        assertEquals(beforeSheet,jdbc.queryForMap("select * from case_sheet where id=?",parent));
    }
    @Test void httpContractMalformedBodiesAndForbiddenResponses() throws Exception {
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(web).build();
        String path="/api/doctors/"+doctor+"/working-hours?clinicId="+clinic;
        admin();assertEquals(200,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)).andReturn().getResponse().getStatus());
        assertEquals(428,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path).contentType("application/json").content(mapper.writeValueAsString(custom(week())))).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path).header("If-Match","\"0\"").contentType("application/json").content("{\"mode\":\"UNKNOWN\"}")).andReturn().getResponse().getStatus());
        login("ROLE_RECEPTIONIST","APPOINTMENT_VIEW");
        assertEquals(403,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path).header("If-Match","\"0\"").contentType("application/json").content(mapper.writeValueAsString(custom(week())))).andReturn().getResponse().getStatus());
        login("ROLE_DOCTOR","DOCTOR_SCHEDULE_SELF_VIEW");assertEquals(200,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/doctors/"+doctor+"/working-hours/effective").param("clinicId",clinic.toString())).andReturn().getResponse().getStatus());
    }
    @Test void migrationGrantsAreDedicatedAndClinicSettingsRemainRestricted() {
        for(String role:List.of("SUPER_ADMIN","ADMIN","DOCTOR","RECEPTIONIST","ATTENDER")) {
            var permissions=jdbc.queryForList("select p.permission_code from role_permission rp join role r on r.id=rp.role_id join permission p on p.id=rp.permission_id where r.role_code=?",String.class,role);
            boolean admin=role.equals("ADMIN")||role.equals("SUPER_ADMIN");
            assertEquals(admin,permissions.contains("DOCTOR_SCHEDULE_VIEW"));assertEquals(admin,permissions.contains("DOCTOR_SCHEDULE_MANAGE"));
            assertEquals(role.equals("DOCTOR"),permissions.contains("DOCTOR_SCHEDULE_SELF_VIEW"));
            assertEquals(admin,permissions.contains("CLINIC_SETTINGS_VIEW"));assertTrue(permissions.contains("APPOINTMENT_VIEW"));
        }
        assertTrue(jdbc.queryForObject("select success from flyway_schema_history where version='32'",Boolean.class));
    }
}
