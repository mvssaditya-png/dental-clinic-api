package com.dentalclinic.doctor.scheduling;

import static com.dentalclinic.doctor.scheduling.DoctorScheduleContracts.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import java.util.Map;
import java.time.LocalDateTime;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/doctors/{doctorId}/working-hours")
public class DoctorScheduleController {
    private final DoctorScheduleService service;
    // Both reads return the coherent configured/effective snapshot; all access is enforced in the service.
    @GetMapping
    public Schedule get(@PathVariable UUID doctorId, @RequestParam(required=false) UUID clinicId) {
        return service.get(clinicId,doctorId);
    }
    @GetMapping("/effective")
    public Schedule effective(@PathVariable UUID doctorId, @RequestParam(required=false) UUID clinicId) {
        return service.get(clinicId,doctorId);
    }
    @PutMapping
    public Schedule save(@PathVariable UUID doctorId, @RequestParam(required=false) UUID clinicId,
                         @RequestHeader(value="If-Match",required=false) String match, @RequestBody Input input) {
        return service.save(clinicId,doctorId,match,input);
    }
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String,Object>> malformedRequest(Exception ignored) {
        return ResponseEntity.badRequest().body(Map.of("timestamp",LocalDateTime.now(),"status",400,
                "error","Bad Request","message","Invalid doctor working hours request"));
    }
}
