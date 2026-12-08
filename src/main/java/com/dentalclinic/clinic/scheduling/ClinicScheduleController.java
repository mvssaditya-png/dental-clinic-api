package com.dentalclinic.clinic.scheduling;
import static com.dentalclinic.clinic.scheduling.ScheduleContracts.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.UUID;
@RestController @RequiredArgsConstructor @RequestMapping("/api/clinics/{clinicId}/operating-configuration")
@PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN') and hasAuthority('CLINIC_SETTINGS_VIEW')")
public class ClinicScheduleController {
 private final ClinicScheduleService service;
 @GetMapping("/weekly") public Weekly get(@PathVariable UUID clinicId){return service.get(clinicId);}
 @PutMapping("/weekly") @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN') and hasAuthority('CLINIC_SETTINGS_VIEW') and hasAuthority('CLINIC_SETTINGS_MANAGE')") public Weekly save(@PathVariable UUID clinicId,@RequestHeader(value="If-Match",required=false)String match,@RequestBody WeeklyInput body){return service.save(clinicId,match,body);}
 @GetMapping("/closures") public ClosurePage list(@PathVariable UUID clinicId,@RequestParam(required=false)LocalDate from,@RequestParam(required=false)LocalDate to,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return service.list(clinicId,from,to,page,size);}
 @GetMapping("/closures/{id}") public Closure getClosure(@PathVariable UUID clinicId,@PathVariable UUID id){return service.getClosure(clinicId,id);}
 @PostMapping("/closures") @ResponseStatus(org.springframework.http.HttpStatus.CREATED) @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN') and hasAuthority('CLINIC_SETTINGS_VIEW') and hasAuthority('CLINIC_SETTINGS_MANAGE')") public Closure create(@PathVariable UUID clinicId,@RequestBody ClosureInput body){return service.write(clinicId,null,null,body,true);}
 @PutMapping("/closures/{id}") @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN') and hasAuthority('CLINIC_SETTINGS_VIEW') and hasAuthority('CLINIC_SETTINGS_MANAGE')") public Closure update(@PathVariable UUID clinicId,@PathVariable UUID id,@RequestHeader(value="If-Match",required=false)String match,@RequestBody ClosureInput body){return service.write(clinicId,id,match,body,false);}
 @PostMapping("/closures/{id}/remove") @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN') and hasAuthority('CLINIC_SETTINGS_VIEW') and hasAuthority('CLINIC_SETTINGS_MANAGE')") public Closure remove(@PathVariable UUID clinicId,@PathVariable UUID id,@RequestHeader(value="If-Match",required=false)String match){return service.remove(clinicId,id,match);}
}
