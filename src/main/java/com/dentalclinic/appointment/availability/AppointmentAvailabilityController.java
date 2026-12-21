package com.dentalclinic.appointment.availability;

import static com.dentalclinic.appointment.availability.AvailabilityContracts.*;
import com.dentalclinic.appointment.dto.AppointmentResponse;
import com.dentalclinic.appointment.service.AppointmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.time.*;
import java.util.*;

@RestController @RequiredArgsConstructor
public class AppointmentAvailabilityController {
    private final AppointmentAvailabilityService service;
    private final AppointmentService appointments;
    @GetMapping("/api/appointments/availability")
    public Result available(@RequestParam(required=false) UUID clinicId, @RequestParam UUID doctorId,
            @RequestParam LocalDate date, @RequestParam int durationMinutes,
            @RequestParam(required=false) UUID excludeAppointmentId) {
        return service.available(clinicId,doctorId,date,durationMinutes,excludeAppointmentId);
    }
    @PutMapping("/api/appointments/{id}/reservation")
    public AppointmentResponse reschedule(@PathVariable UUID id,
            @RequestHeader(value="If-Match",required=false) String match,@RequestBody Reschedule request) {
        return appointments.reschedule(id,match,request);
    }
    @GetMapping("/api/clinics/{clinicId}/operating-configuration/slot-interval")
    public SlotSettings settings(@PathVariable UUID clinicId) {return service.getSettings(clinicId);}
    @PutMapping("/api/clinics/{clinicId}/operating-configuration/slot-interval")
    public SlotSettings settings(@PathVariable UUID clinicId,@RequestHeader(value="If-Match",required=false) String match,
            @RequestBody SlotInput input) {return service.saveSettings(clinicId,match,input);}
    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    public ResponseEntity<?> malformed(Exception e) {return ResponseEntity.badRequest().body(Map.of("status",400,"code","INVALID_REQUEST","message","Invalid availability request"));}
}
