package com.dentalclinic.doctor.scheduling;

import com.dentalclinic.clinic.scheduling.ScheduleContracts.Day;
import com.dentalclinic.clinic.scheduling.ScheduleContracts.Session;
import java.time.DayOfWeek;
import java.util.List;
import java.util.UUID;

public final class DoctorScheduleContracts {
    private DoctorScheduleContracts() {}
    public enum Mode { FOLLOW_CLINIC_HOURS, CUSTOM_HOURS }
    public enum Coverage { WITHIN_CLINIC_HOURS, PARTIALLY_OUTSIDE, OUTSIDE_CLINIC_HOURS, CLINIC_UNCONFIGURED }
    public record Input(Mode mode, List<Day> customDays) {}
    public record SessionCoverage(DayOfWeek day, Session session, Coverage coverage) {}
    public record Effective(boolean configured, List<Day> days, List<SessionCoverage> coverage) {}
    public record Schedule(UUID doctorId, UUID clinicId, String doctorName, boolean doctorActive,
                           Mode mode, boolean configurationSaved, boolean customConfigured,
                           List<Day> customDays, boolean clinicConfigured, long clinicVersion,
                           String timezone, Effective effective, long version,
                           boolean canView, boolean canManage) {}
}
