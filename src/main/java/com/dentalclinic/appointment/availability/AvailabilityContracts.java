package com.dentalclinic.appointment.availability;

import java.time.*;
import java.util.*;
import com.dentalclinic.clinic.scheduling.ScheduleContracts.Session;

public final class AvailabilityContracts {
    private AvailabilityContracts() {}
    public enum Reason { SCHEDULE_NOT_CONFIGURED, INACTIVE_DOCTOR, CLINIC_CLOSED, DOCTOR_NOT_WORKING,
        DOCTOR_UNAVAILABLE, NO_REMAINING_AVAILABILITY, PAST_DATE }
    public record Result(UUID clinicId, UUID doctorId, LocalDate date, String timezone, int durationMinutes,
                         int slotIntervalMinutes, boolean configured, List<Session> effectiveSessions,
                         List<Session> slots, List<Reason> reasons) {}
    public record SlotSettings(UUID clinicId, int slotIntervalMinutes, long version) {}
    public record SlotInput(Integer slotIntervalMinutes) {}
    public record Reschedule(UUID clinicId, UUID doctorId, LocalDate appointmentDate,
                             LocalTime startTime, LocalTime endTime) {}
}
