package com.dentalclinic.doctor.controller;
import com.dentalclinic.doctor.service.DoctorManagementService;
import com.dentalclinic.doctor.service.DoctorManagementService.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import java.util.UUID;
@RestController @RequestMapping("/api/doctors/management") @RequiredArgsConstructor
public class DoctorManagementController {
 private final DoctorManagementService service;
 @GetMapping @PreAuthorize("hasAnyAuthority('USER_VIEW','DOCTOR_DIRECTORY_VIEW','DOCTOR_SELF_VIEW')") public Page list(@RequestParam(required=false) UUID clinicId,@RequestParam(defaultValue="") String search,@RequestParam(required=false) Boolean active,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return service.list(clinicId,search,active,page,size);}
 @GetMapping("/{id}") @PreAuthorize("hasAnyAuthority('USER_VIEW','DOCTOR_DIRECTORY_VIEW','DOCTOR_SELF_VIEW')") public Profile get(@RequestParam(required=false) UUID clinicId,@PathVariable UUID id){return service.get(clinicId,id);}
 @PutMapping("/{id}") @PreAuthorize("hasAuthority('USER_EDIT')") public Profile edit(@RequestParam(required=false) UUID clinicId,@PathVariable UUID id,@RequestHeader(value="If-Match",required=false) String match,@RequestBody Edit input){return service.edit(clinicId,id,match,input);}
 @PatchMapping("/{id}/status") @PreAuthorize("hasAuthority('USER_EDIT')") public Profile status(@RequestParam(required=false) UUID clinicId,@PathVariable UUID id,@RequestHeader(value="If-Match",required=false) String match,@RequestBody Status input){return service.status(clinicId,id,match,input);}
}
