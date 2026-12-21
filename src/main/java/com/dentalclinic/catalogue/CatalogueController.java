package com.dentalclinic.catalogue;

import com.dentalclinic.clinic.service.TenantClinicResolver;
import com.dentalclinic.security.util.SecurityUtils;
import com.dentalclinic.casesheet.service.*;
import java.math.BigDecimal;
import java.util.*;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/billing/{resource:services|service-categories}")
@RequiredArgsConstructor
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class CatalogueController {
    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    public org.springframework.http.ResponseEntity<?> malformed(){
        return org.springframework.http.ResponseEntity.badRequest().body(Map.of("status",400,"message","Invalid catalogue request"));
    }
    private final JdbcTemplate db;
    private final TenantClinicResolver resolver;
    private final ObjectMapper mapper;
    public record Input(String name,String description,UUID categoryId,BigDecimal unitPrice,String currency,UUID procedureId){}
    public record Status(Boolean active,String reason){}
    public record Item(UUID id,UUID clinicId,String name,String description,boolean active,long version,
        UUID createdBy,OffsetDateTime createdAt,UUID updatedBy,OffsetDateTime updatedAt,
        String serviceCode,UUID categoryId,BigDecimal unitPrice,String currency,UUID procedureId,
        String createdByName,String updatedByName){}
    public record Audit(long id,UUID clinicId,UUID resourceId,String event,UUID changedBy,OffsetDateTime changedAt,
        JsonNode previousState,JsonNode newState,String changedByName){}
    public record Page<T>(List<T> content,int page,int size,long totalElements,long totalPages){}

    private UUID scope(UUID requested,String permission){
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null||!auth.isAuthenticated()||auth.getAuthorities().stream().noneMatch(
            a->("BILLING_CATALOGUE_"+permission).equals(a.getAuthority())))throw new AccessDeniedException("Access denied");
        UUID id=resolver.resolve(SecurityUtils.getCurrentUser(),requested,"Select a clinic").getId();
        if(requested!=null&&!requested.equals(id))throw new EntryException(404,"Clinic not found");
        return id;
    }
    private static String table(String resource){
        return switch(resource){
            case "services" -> "billing_service";
            case "service-categories" -> "billing_service_category";
            default -> throw new EntryException(404,"Resource not found");
        };
    }
    // Only resolve the recorded actor in this clinic or a clinic-less platform administrator.
    private static String actorName(String column){
        return "(select nullif(trim(concat_ws(' ',u.first_name,u.last_name)), '') from app_user u "
            +"where u.id=entry."+column+" and (u.clinic_id=entry.clinic_id or (u.clinic_id is null "
            +"and exists(select 1 from user_role ur join role r on r.id=ur.role_id "
            +"where ur.user_id=u.id and r.role_code='SUPER_ADMIN'))))";
    }
    private Item row(java.sql.ResultSet r,boolean service)throws java.sql.SQLException{
        return new Item(r.getObject("id",UUID.class),r.getObject("clinic_id",UUID.class),r.getString("name"),
            r.getString("description"),r.getBoolean("active"),r.getLong("version"),r.getObject("created_by",UUID.class),
            r.getObject("created_at",OffsetDateTime.class),r.getObject("updated_by",UUID.class),r.getObject("updated_at",OffsetDateTime.class),
            service?r.getString("service_code"):null,service?r.getObject("category_id",UUID.class):null,
            service?r.getBigDecimal("unit_price"):null,service?r.getString("currency"):null,service?r.getObject("procedure_id",UUID.class):null,
            r.getString("creator_name"),r.getString("updater_name"));
    }
    private Item find(String resource,UUID c,UUID id,boolean lock){
        return db.query("select entry.*,"+actorName("created_by")+" as creator_name,"+actorName("updated_by")
            +" as updater_name from "+table(resource)+" entry where clinic_id=? and id=?"+(lock?" for update of entry":""),
            (r,i)->row(r,resource.equals("services")),c,id).stream().findFirst().orElseThrow(()->new EntryException(404,"Catalogue record not found"));
    }
    private static void check(boolean ok,String message){if(!ok)throw new EntryException(400,message);}
    private static void bounds(int page,int size){check(page>=0&&size>=1&&size<=100,"Invalid page or size");}

    @GetMapping
    public Page<Item> list(@PathVariable String resource,@RequestParam(required=false) UUID clinicId,
        @RequestParam(defaultValue="") String search,@RequestParam(required=false) Boolean active,
        @RequestParam(required=false) UUID categoryId,@RequestParam(required=false) UUID procedureId,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        UUID c=scope(clinicId,"VIEW");
        bounds(page,size);
        boolean service=resource.equals("services");
        check(service||categoryId==null&&procedureId==null,"Service filters require services");
        String sql=" from "+table(resource)+" where clinic_id=?";
        List<Object> args=new ArrayList<>(List.of(c));
        if(active!=null){sql+=" and active=?";args.add(active);}
        if(categoryId!=null){sql+=" and category_id=?";args.add(categoryId);}
        if(procedureId!=null){sql+=" and procedure_id=?";args.add(procedureId);}
        if(!search.isBlank()){
            sql+=" and (strpos(lower(name),lower(?))>0";
            args.add(search.strip());
            if(service){sql+=" or strpos(lower(service_code),lower(?))>0";args.add(search.strip());}
            sql+=")";
        }
        long count=db.queryForObject("select count(*)"+sql,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        var rows=db.query("select *,null as creator_name,null as updater_name"+sql+" order by lower(name),id limit ? offset ?",(r,i)->row(r,service),args.toArray());
        return new Page<>(rows,page,size,count,(count+size-1)/size);
    }
    @GetMapping("/{id}")
    public Item detail(@PathVariable String resource,@RequestParam(required=false) UUID clinicId,@PathVariable UUID id){
        return find(resource,scope(clinicId,"VIEW"),id,false);
    }
    @GetMapping("/{id}/audit")
    public Page<Audit> audit(@PathVariable String resource,@RequestParam(required=false) UUID clinicId,@PathVariable UUID id,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        UUID c=scope(clinicId,"AUDIT_VIEW");
        bounds(page,size);find(resource,c,id,false);
        String sql=" from billing_catalogue_audit entry where clinic_id=? and resource=? and resource_id=?";
        long count=db.queryForObject("select count(*)"+sql,Long.class,c,table(resource),id);
        var rows=db.query("select entry.*,"+actorName("changed_by")+" as actor_name"+sql+" order by id desc limit ? offset ?",(r,i)->new Audit(r.getLong("id"),c,id,
            r.getString("event"),r.getObject("changed_by",UUID.class),r.getObject("changed_at",OffsetDateTime.class),
            r.getString("previous_state")==null?null:mapper.readTree(r.getString("previous_state")),mapper.readTree(r.getString("new_state")),r.getString("actor_name")),
            c,table(resource),id,size,(long)page*size);
        return new Page<>(rows,page,size,count,(count+size-1)/size);
    }
    private void eligible(UUID c,UUID category,UUID procedure){
        check(category!=null&&!db.queryForList("select id from billing_service_category where clinic_id=? and id=? and active for share",UUID.class,c,category).isEmpty(),"Select an active category");
        if(procedure!=null)check(!db.queryForList("select id from procedure_master where clinic_id=? and id=? and is_active for share",UUID.class,c,procedure).isEmpty(),"Select an active procedure");
        var currencies=db.queryForList("select currency from clinic_settings where clinic_id=? for share",String.class,c);
        check(currencies.isEmpty()||currencies.equals(List.of("INR")),"Only INR clinics are supported");
    }
    private Item locked(String resource,UUID c,UUID id,String match){
        long version=CaseSheetEntryService.version(match);
        Item item=find(resource,c,id,true);
        if(item.version()!=version)throw new EntryException(412,"Catalogue record changed. Reload and review.");
        return item;
    }
    @PostMapping @Transactional @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Item create(@PathVariable String resource,@RequestParam(required=false) UUID clinicId,@RequestBody Input body){
        return write(resource,scope(clinicId,"MANAGE"),null,body);
    }
    @PutMapping("/{id}") @Transactional
    public Item edit(@PathVariable String resource,@RequestParam(required=false) UUID clinicId,@PathVariable UUID id,
        @RequestHeader(value="If-Match",required=false) String match,@RequestBody Input body){
        UUID c=scope(clinicId,"MANAGE");
        locked(resource,c,id,match);
        return write(resource,c,id,body);
    }
    private Item write(String resource,UUID c,UUID id,Input b){
        check(b!=null&&b.name()!=null&&!b.name().isBlank()&&b.name().length()<=200,"Name must contain 1 to 200 characters");
        check(b.description()==null||b.description().length()<=1000,"Description exceeds 1000 characters");
        UUID actor=SecurityUtils.getCurrentUserId();
        String name=b.name().strip();
        if(resource.equals("services")){
            check(b.currency()==null||"INR".equals(b.currency()),"Only INR is supported");
            check(b.unitPrice()!=null&&b.unitPrice().signum()>=0&&b.unitPrice().scale()<=2&&b.unitPrice().compareTo(new BigDecimal("9999999999.99"))<=0,"Invalid INR unit price");
            eligible(c,b.categoryId(),b.procedureId());
            if(id==null){
                long number=db.queryForObject("insert into billing_service_counter values (?,1) on conflict(clinic_id) do update set last_number=billing_service_counter.last_number+1 returning last_number",Long.class,c);
                id=db.queryForObject("insert into billing_service(clinic_id,name,description,category_id,unit_price,currency,procedure_id,created_by,updated_by,service_code) values(?,?,?,?,?,'INR',?,?,?,?) returning id",
                    UUID.class,c,name,b.description(),b.categoryId(),b.unitPrice().setScale(2),b.procedureId(),actor,actor,String.format(Locale.ROOT,"SRV%04d",number));
            }else db.update("update billing_service set name=?,description=?,category_id=?,unit_price=?,procedure_id=?,updated_by=?,updated_at=clock_timestamp(),version=version+1 where clinic_id=? and id=?",
                name,b.description(),b.categoryId(),b.unitPrice().setScale(2),b.procedureId(),actor,c,id);
        }else try{
            check(b.categoryId()==null&&b.procedureId()==null&&b.currency()==null&&b.unitPrice()==null,"Unexpected category fields");
            if(id==null)id=db.queryForObject("insert into billing_service_category(clinic_id,name,description,created_by,updated_by) values(?,?,?,?,?) returning id",UUID.class,c,name,b.description(),actor,actor);
            else db.update("update billing_service_category set name=?,description=?,updated_by=?,updated_at=clock_timestamp(),version=version+1 where clinic_id=? and id=?",name,b.description(),actor,c,id);
        }catch(DuplicateKeyException ex){throw new EntryException(409,"Category name already exists");}
        return find(resource,c,id,false);
    }

    @PatchMapping("/{id}/status") @Transactional
    public Item status(@PathVariable String resource,@RequestParam(required=false) UUID clinicId,@PathVariable UUID id,
        @RequestHeader(value="If-Match",required=false) String match,@RequestBody Status body){
        UUID c=scope(clinicId,"MANAGE");
        Item item=locked(resource,c,id,match);
        check(body!=null&&body.active()!=null&&body.active()!=item.active(),"Choose a different status");
        String reason=body.reason()==null?null:body.reason().strip();
        check(reason==null||reason.length()<=500,"Reason exceeds 500 characters");
        if(!body.active()){
            check(reason!=null&&!reason.isBlank(),"Provide a deactivation reason");
            if(resource.equals("service-categories")&&Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from billing_service where clinic_id=? and category_id=? and active)",Boolean.class,c,id)))
                throw new EntryException(409,"Deactivate or move active services first");
        }else if(resource.equals("services"))eligible(c,item.categoryId(),item.procedureId());
        db.update("update "+table(resource)+" set active=?,status_reason=?,updated_by=?,updated_at=clock_timestamp(),version=version+1 where clinic_id=? and id=?",body.active(),reason,SecurityUtils.getCurrentUserId(),c,id);
        return find(resource,c,id,false);
    }
}
