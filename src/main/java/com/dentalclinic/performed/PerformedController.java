package com.dentalclinic.performed;
import com.dentalclinic.performed.PerformedContracts.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
@RestController @RequiredArgsConstructor
@RequestMapping("/api/consultations/{consultationId}/performed-procedures")
@PreAuthorize("hasAuthority('CONSULTATION_VIEW') and hasAuthority('CASE_SHEET_VIEW')")
public class PerformedController {
 private final PerformedService service;
 @GetMapping public Page list(@PathVariable UUID consultationId,@RequestParam(required=false) UUID clinicId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return service.list(consultationId,clinicId,page,size);}
 @GetMapping("/{id}") public Row get(@PathVariable UUID consultationId,@PathVariable UUID id,@RequestParam(required=false) UUID clinicId){return service.get(consultationId,clinicId,id);}
 @PostMapping @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
 @PreAuthorize("hasAuthority('CONSULTATION_VIEW') and hasAuthority('CASE_SHEET_VIEW') and hasAuthority('CONSULTATION_MANAGE') and hasAuthority('CASE_SHEET_EDIT') and hasAuthority('PROCEDURE_VIEW') and (#request.treatmentPlanItemId() == null or hasAuthority('TREATMENT_PLAN_VIEW'))")
 public Row create(@PathVariable UUID consultationId,@RequestParam(required=false) UUID clinicId,@RequestBody Draft request){return service.create(consultationId,clinicId,request);}
 @PutMapping("/{id}")
 @PreAuthorize("hasAuthority('CONSULTATION_VIEW') and hasAuthority('CASE_SHEET_VIEW') and hasAuthority('CONSULTATION_MANAGE') and hasAuthority('CASE_SHEET_EDIT')")
 public Row update(@PathVariable UUID consultationId,@PathVariable UUID id,@RequestParam(required=false) UUID clinicId,@RequestHeader(value="If-Match",required=false) String match,@RequestBody Draft request){return service.update(consultationId,clinicId,id,match,request);}
 @PostMapping("/{id}/complete")
 @PreAuthorize("hasAuthority('CONSULTATION_VIEW') and hasAuthority('CASE_SHEET_VIEW') and hasAuthority('CONSULTATION_MANAGE') and hasAuthority('CASE_SHEET_EDIT')")
 public Row complete(@PathVariable UUID consultationId,@PathVariable UUID id,@RequestParam(required=false) UUID clinicId,@RequestHeader(value="If-Match",required=false) String match){return service.transition(consultationId,clinicId,id,match,false,null);}
 @PostMapping("/{id}/entered-in-error")
 @PreAuthorize("hasAuthority('CONSULTATION_VIEW') and hasAuthority('CASE_SHEET_VIEW') and hasAuthority('CONSULTATION_MANAGE') and hasAuthority('CASE_SHEET_EDIT')")
 public Row error(@PathVariable UUID consultationId,@PathVariable UUID id,@RequestParam(required=false) UUID clinicId,@RequestHeader(value="If-Match",required=false) String match,@RequestBody Correction request){return service.transition(consultationId,clinicId,id,match,true,request.reason());}
}
