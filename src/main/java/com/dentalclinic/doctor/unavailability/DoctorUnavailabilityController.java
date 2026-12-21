package com.dentalclinic.doctor.unavailability;

import static com.dentalclinic.doctor.unavailability.UnavailabilityContracts.*;
import com.dentalclinic.doctor.unavailability.UnavailabilityContracts.Record;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.time.*;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/doctors/{doctorId}/unavailability")
public class DoctorUnavailabilityController {
    private final DoctorUnavailabilityService service;
    @GetMapping public Page list(@PathVariable UUID doctorId,@RequestParam(required=false) UUID clinicId,
            @RequestParam(required=false) LocalDate fromDate,@RequestParam(required=false) LocalDate toDate,
            @RequestParam(required=false) Status status,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.list(clinicId,doctorId,fromDate,toDate,status,page,size);
    }
    @GetMapping("/{id}") public Record get(@PathVariable UUID doctorId,@PathVariable UUID id,@RequestParam(required=false) UUID clinicId) { return service.get(clinicId,doctorId,id); }
    @PostMapping("/impact-preview") public Preview preview(@PathVariable UUID doctorId,@RequestParam(required=false) UUID clinicId,@RequestBody PreviewRequest input) { return service.preview(clinicId,doctorId,input); }
    @PostMapping public ResponseEntity<Record> create(@PathVariable UUID doctorId,@RequestParam(required=false) UUID clinicId,@RequestBody Save input) { return ResponseEntity.status(201).body(service.save(clinicId,doctorId,null,null,input)); }
    @PutMapping("/{id}") public Record update(@PathVariable UUID doctorId,@PathVariable UUID id,@RequestParam(required=false) UUID clinicId,@RequestHeader(value="If-Match",required=false) String match,@RequestBody Save input) { return service.save(clinicId,doctorId,id,match,input); }
    @PostMapping("/{id}/cancel") public Record cancel(@PathVariable UUID doctorId,@PathVariable UUID id,@RequestParam(required=false) UUID clinicId,@RequestHeader(value="If-Match",required=false) String match,@RequestBody Cancel input) { return service.cancel(clinicId,doctorId,id,match,input); }
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String,Object>> malformed(Exception ignored) { return ResponseEntity.badRequest().body(Map.of("timestamp",LocalDateTime.now(),"status",400,"error","Bad Request","message","Invalid doctor unavailability request")); }
}
