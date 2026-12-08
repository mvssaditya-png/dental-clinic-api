package com.dentalclinic.doctor.scheduling;

import static com.dentalclinic.doctor.scheduling.DoctorScheduleContracts.*;
import com.dentalclinic.clinic.scheduling.ScheduleContracts.*;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Weekly calculation only: not booking availability and not date-specific closure handling. */
public final class EffectiveDoctorHours {
    private EffectiveDoctorHours() {}

    public static Effective resolve(Mode mode, List<Day> custom, Weekly clinic) {
        if (!clinic.configured()) {
            var coverage = mode == Mode.CUSTOM_HOURS ? custom.stream().flatMap(day -> day.sessions().stream()
                    .map(session -> new SessionCoverage(day.day(), session, Coverage.CLINIC_UNCONFIGURED))).toList()
                    : List.<SessionCoverage>of();
            return new Effective(false, List.of(), coverage);
        }
        if (mode == Mode.FOLLOW_CLINIC_HOURS) return new Effective(true, clinic.days(), List.of());
        var days = new ArrayList<Day>();
        var coverage = new ArrayList<SessionCoverage>();
        for (var day : custom) {
            var clinicDay = clinic.days().stream().filter(d -> d.day() == day.day()).findFirst().orElseThrow();
            var intersections = new ArrayList<Session>();
            for (var session : day.sessions()) {
                long covered = 0;
                for (var window : clinicDay.sessions()) {
                    var start = session.start().isAfter(window.start()) ? session.start() : window.start();
                    var end = session.end().isBefore(window.end()) ? session.end() : window.end();
                    if (start.isBefore(end)) {
                        intersections.add(new Session(start, end));
                        covered += Duration.between(start, end).toMinutes();
                    }
                }
                var status = covered == 0 ? Coverage.OUTSIDE_CLINIC_HOURS
                        : covered == Duration.between(session.start(), session.end()).toMinutes()
                        ? Coverage.WITHIN_CLINIC_HOURS : Coverage.PARTIALLY_OUTSIDE;
                coverage.add(new SessionCoverage(day.day(), session, status));
            }
            days.add(new Day(day.day(), !intersections.isEmpty(), List.copyOf(intersections)));
        }
        return new Effective(true, List.copyOf(days), List.copyOf(coverage));
    }
}
