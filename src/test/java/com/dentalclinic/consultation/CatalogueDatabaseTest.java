package com.dentalclinic.consultation;

import com.dentalclinic.catalogue.CatalogueController;
import com.dentalclinic.catalogue.CatalogueController.*;
import com.dentalclinic.casesheet.service.EntryException;
import com.dentalclinic.user.entity.AppUser;
import java.util.*;
import java.util.concurrent.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CONSULTATION_LIFECYCLE_TEST_DATABASE",matches="true")
class CatalogueDatabaseTest extends ConsultationLifecycleDatabaseTest {
    @Autowired CatalogueController api;
    static final String C="service-categories",S="services",ZERO="\"0\"",ONE="\"1\"";
    static final Status OFF=new Status(false,"Retired"),ON=new Status(true,null);
    void admin(){login("ROLE_ADMIN","BILLING_CATALOGUE_VIEW","BILLING_CATALOGUE_MANAGE","BILLING_CATALOGUE_AUDIT_VIEW");}
    Input name(String n){return new Input(n,null,null,null,null,null);}
    UUID category(){admin();return api.create(C,clinic,name("Dental")).id();}
    Input service(UUID c,String price,UUID p){return new Input("Care %_","notes",c,new BigDecimal(price),"INR",p);}
    Item create(UUID c){return api.create(S,clinic,service(c,"0",null));}
    void error(int status,Runnable call){assertEquals(status,assertThrows(EntryException.class,call::run).status);}
    @Test void namesAreScopedAndAuditIdentityIsRetained(){
        UUID c=category(),s=create(c).id();
        assertEquals("Test actor",api.detail(C,clinic,c).createdByName());
        assertEquals("Test actor",api.detail(S,clinic,s).updatedByName());
        jdbc.update("update app_user set last_name='Renamed' where id=?",user);
        assertEquals("Test actor Renamed",api.audit(S,clinic,s,0,20).content().get(0).changedByName());
        UUID other=UUID.randomUUID();
        jdbc.update("insert into clinic(id,clinic_code,clinic_name) values (?,?,'Other')",other,other.toString());
        jdbc.update("update app_user set clinic_id=? where id=?",other,user);
        assertNull(api.detail(S,clinic,s).createdByName());
        assertNull(api.detail(C,clinic,c).updatedByName());
        var event=api.audit(C,clinic,c,0,20).content().get(0);
        assertNull(event.changedByName());
        assertEquals(user,event.changedBy());
    }
    @Test void categories(){
        UUID c=category();
        error(409,()->api.create(C,clinic,name(" dental ")));
        error(400,()->api.create(C,clinic,name(" ")));
        api.edit(C,clinic,c,ZERO,name("Other"));
        error(412,()->api.status(C,clinic,c,ZERO,OFF));
        api.status(C,clinic,c,ONE,OFF);
        error(400,()->create(c));
        api.status(C,clinic,c,"\"2\"",ON);
        assertEquals(4,api.audit(C,clinic,c,0,20).totalElements());
    }
    @Test void inactive(){
        UUID c=category(),id=create(c).id();
        error(409,()->api.status(C,clinic,c,ZERO,OFF));
        error(400,()->api.status(S,clinic,id,ZERO,new Status(false," ")));
        api.status(S,clinic,id,ZERO,OFF);
        assertFalse(api.detail(S,clinic,id).active());
        assertEquals(1,api.list(S,clinic,"",false,c,null,0,1).totalElements());
        api.status(C,clinic,c,ZERO,OFF);
        error(400,()->api.status(S,clinic,id,ONE,ON));
        api.status(C,clinic,c,ONE,ON);
        api.status(S,clinic,id,ONE,ON);
        assertTrue(api.detail(S,clinic,id).active());
    }
    @ParameterizedTest @ValueSource(strings={"-1","1.001","10000000000","1.000"})
    void invalid(String amount){UUID c=category();error(400,()->api.create(S,clinic,service(c,amount,null)));}
    @Test void references(){
        UUID c=category(),p=UUID.randomUUID();
        error(400,()->create(p));
        error(400,()->api.create(S,clinic,service(c,"1",p)));
        error(400,()->api.create(S,clinic,new Input("A",null,c,BigDecimal.ONE,"USD",null)));
        jdbc.update("insert into procedure_master(id,clinic_id,procedure_code,procedure_name) values (?,?,?,'Scaling')",p,clinic,p.toString());
        for(String price:List.of("12","13"))api.create(S,clinic,service(c,price,p));
        assertEquals(2,api.list(S,clinic,"%_",true,c,p,1,1).totalPages());
        assertEquals(1,api.list(S,clinic,"srv0001",null,null,null,0,20).content().size());
        error(400,()->api.list(S,clinic,"",null,null,null,0,101));
        jdbc.update("update procedure_master set is_active=false where id=?",p);
        error(400,()->api.create(S,clinic,service(c,"1",p)));
    }
    @Test void audit(){
        UUID c=category(),id=create(c).id();
        error(428,()->api.edit(S,clinic,id,null,service(c,"1",null)));
        error(400,()->api.edit(S,clinic,id,"0",service(c,"1",null)));
        api.edit(S,clinic,id,ZERO,service(c,"12.34",null));
        error(412,()->api.edit(S,clinic,id,ZERO,service(c,"1",null)));
        var page=api.audit(S,clinic,id,0,20);
        assertEquals(2,page.totalElements());
        var event=page.content().get(0);
        assertEquals(user,event.changedBy());
        assertEquals("PRICE_CHANGED",event.event());
        assertEquals(0,event.previousState().get("unit_price").asInt());
        assertEquals("12.34",event.newState().get("unit_price").asText());
        for(String op:List.of("delete from billing_catalogue_audit","update billing_catalogue_audit set event='X'"))
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update(op+" where resource_id=?",id));
    }
    @Test void rollback(){
        UUID c=category(),id=create(c).id();
        new TransactionTemplate(transactions).executeWithoutResult(tx->{api.status(S,clinic,id,ZERO,OFF);tx.setRollbackOnly();});
        assertTrue(api.detail(S,clinic,id).active());
        assertEquals(1,api.audit(S,clinic,id,0,20).totalElements());
    }
    @ParameterizedTest @ValueSource(strings={"DOCTOR","RECEPTIONIST","ATTENDER","ADMIN"})
    void permissions(String role){
        UUID c=category();
        login("ROLE_"+role,"APPOINTMENT_CREATE");
        assertThrows(AccessDeniedException.class,()->api.detail(C,clinic,c));
        login("ROLE_"+role,"BILLING_CATALOGUE_VIEW");
        assertEquals(c,api.detail(C,clinic,c).id());
        assertThrows(AccessDeniedException.class,()->create(c));
        assertThrows(AccessDeniedException.class,()->api.audit(C,clinic,c,0,20));
    }
    @Test void scope(){
        UUID c=category(),other=UUID.randomUUID();
        jdbc.update("insert into clinic(id,clinic_code,clinic_name) values (?,?,'Other')",other,other.toString());
        error(404,()->api.detail(C,other,c));
        actor=AppUser.builder().id(user).build();
        login("ROLE_SUPER_ADMIN","BILLING_CATALOGUE_VIEW","BILLING_CATALOGUE_MANAGE");
        assertThrows(IllegalArgumentException.class,()->api.detail(C,null,c));
        assertEquals(c,api.detail(C,clinic,c).id());
        error(404,()->api.detail(C,other,c));
        error(400,()->api.create(S,other,service(c,"1",null)));
    }
    List<Integer> compete(Runnable... calls)throws Exception{
        var pool=Executors.newFixedThreadPool(calls.length);
        var gate=new CyclicBarrier(calls.length);
        try{
            var tasks=Arrays.stream(calls).map(call->pool.submit(()->{
                admin();try{gate.await(5,TimeUnit.SECONDS);call.run();return 200;}
                catch(EntryException e){return e.status;}finally{clear();}
            })).toList();
            List<Integer> results=new ArrayList<>();
            for(var f:tasks)results.add(f.get(15,TimeUnit.SECONDS));
            Collections.sort(results);return results;
        }finally{pool.shutdownNow();}
    }
    @Test void concurrentCodes()throws Exception{
        UUID c=category();
        assertEquals(List.of(200,200,200),compete(()->create(c),()->create(c),()->create(c)));
        assertEquals(3,api.list(S,clinic,"",true,c,null,0,20).content().stream().map(Item::serviceCode).distinct().count());
    }
    @Test void concurrentPrice()throws Exception{
        UUID c=category(),id=create(c).id();
        assertEquals(List.of(200,412),compete(()->api.edit(S,clinic,id,ZERO,service(c,"1",null)),()->api.edit(S,clinic,id,ZERO,service(c,"2",null))));
        assertEquals(2,api.audit(S,clinic,id,0,20).totalElements());
    }
    @Test void concurrentStatus()throws Exception{
        UUID c=category(),id=create(c).id();
        Runnable off=()->api.status(S,clinic,id,ZERO,OFF);
        assertEquals(List.of(200,412),compete(off,off));
    }
    @Test void categoryVsCreate()throws Exception{
        UUID c=category();
        assertTrue(List.of(List.of(200,400),List.of(200,409)).contains(compete(()->create(c),()->api.status(C,clinic,c,ZERO,OFF))));
    }
    @Test void categoryVsActivate()throws Exception{
        UUID c=category(),id=create(c).id();
        api.status(S,clinic,id,ZERO,OFF);
        assertTrue(List.of(List.of(200,400),List.of(200,409)).contains(compete(()->api.status(S,clinic,id,ONE,ON),()->api.status(C,clinic,c,ZERO,OFF))));
    }
}
