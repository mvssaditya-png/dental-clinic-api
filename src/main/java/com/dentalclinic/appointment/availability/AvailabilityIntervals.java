package com.dentalclinic.appointment.availability;

import com.dentalclinic.clinic.scheduling.ScheduleContracts.Session;
import java.time.*;
import java.util.*;

/** Half-open intervals. Session boundaries are intentionally never merged. */
public final class AvailabilityIntervals {
    private AvailabilityIntervals() {}
    public static List<Session> subtract(List<Session> sessions, List<Session> blocks) {
        List<Session> result = new ArrayList<>(sessions);
        for (var block : blocks) {
            var next = new ArrayList<Session>();
            for (var s : result) {
                if (!s.start().isBefore(block.end()) || !block.start().isBefore(s.end())) next.add(s);
                else {
                    if (s.start().isBefore(block.start())) next.add(new Session(s.start(), block.start()));
                    if (block.end().isBefore(s.end())) next.add(new Session(block.end(), s.end()));
                }
            }
            result = next;
        }
        return result.stream().sorted(Comparator.comparing(Session::start)).toList();
    }
    public static boolean contains(List<Session> sessions, LocalTime start, LocalTime end) {
        return sessions.stream().anyMatch(s -> !start.isBefore(s.start()) && !end.isAfter(s.end()));
    }
    /** Reject gaps, folds and any offset transition inside the booked interval. */
    public static boolean unambiguous(LocalDate date, LocalTime start, LocalTime end, ZoneId zone) {
        var a = date.atTime(start); var b = date.atTime(end);
        var offsets = zone.getRules().getValidOffsets(a);
        var ends = zone.getRules().getValidOffsets(b);
        if (offsets.size()!=1 || ends.size()!=1 || !offsets.get(0).equals(ends.get(0))) return false;
        var transition = zone.getRules().nextTransition(a.toInstant(offsets.get(0)));
        return transition == null || !transition.getInstant().isBefore(b.toInstant(ends.get(0)));
    }
    public static List<Session> slots(List<Session> free, LocalDate date, ZoneId zone, int duration, int step, Instant now) {
        var slots = new ArrayList<Session>();
        for (int minute=0; minute+duration<1440; minute+=step) {
            var start=LocalTime.ofSecondOfDay(minute*60L); var end=start.plusMinutes(duration);
            if (contains(free,start,end) && unambiguous(date,start,end,zone)
                    && !date.atTime(start).atZone(zone).toInstant().isBefore(now)) slots.add(new Session(start,end));
        }
        return List.copyOf(slots);
    }
}
