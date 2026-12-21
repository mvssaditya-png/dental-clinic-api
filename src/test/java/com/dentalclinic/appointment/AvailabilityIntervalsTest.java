package com.dentalclinic.appointment;

import com.dentalclinic.appointment.availability.AvailabilityIntervals;
import com.dentalclinic.clinic.scheduling.ScheduleContracts.Session;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AvailabilityIntervalsTest {
    Session s(String a,String b){return new Session(LocalTime.parse(a),LocalTime.parse(b));}
    @Test void subtractionAndAdjacency(){assertEquals(List.of(s("09:00","10:00"),s("11:00","12:00")),AvailabilityIntervals.subtract(List.of(s("09:00","12:00")),List.of(s("10:00","11:00"))));assertEquals(List.of(s("09:00","10:00")),AvailabilityIntervals.subtract(List.of(s("09:00","10:00")),List.of(s("10:00","11:00"))));}
    @Test void durationAndMidnightAlignment(){var slots=AvailabilityIntervals.slots(List.of(s("09:07","11:00")),LocalDate.of(2030,1,1),ZoneId.of("Asia/Kolkata"),40,15,Instant.EPOCH);assertEquals(s("09:15","09:55"),slots.get(0));assertEquals(s("10:15","10:55"),slots.get(slots.size()-1));}
    @Test void adjacentSessionBoundaryNotMerged(){assertFalse(AvailabilityIntervals.contains(List.of(s("09:00","10:00"),s("10:00","11:00")),LocalTime.of(9,30),LocalTime.of(10,30)));}
    @Test void allMinuteDurations(){for(int step:List.of(5,10,15,20,30,60)){var slots=AvailabilityIntervals.slots(List.of(s("09:00","12:00")),LocalDate.of(2030,1,1),ZoneId.of("UTC"),7,step,Instant.EPOCH);assertEquals(7,Duration.between(slots.get(0).start(),slots.get(0).end()).toMinutes());assertTrue(slots.stream().allMatch(v->(v.start().getHour()*60+v.start().getMinute())%step==0));}}
    @Test void dstGapFoldAndCrossingRejected(){var zone=ZoneId.of("America/New_York");assertFalse(AvailabilityIntervals.unambiguous(LocalDate.of(2027,3,14),LocalTime.of(2,0),LocalTime.of(2,30),zone));assertFalse(AvailabilityIntervals.unambiguous(LocalDate.of(2027,11,7),LocalTime.of(1,0),LocalTime.of(1,30),zone));assertFalse(AvailabilityIntervals.unambiguous(LocalDate.of(2027,3,14),LocalTime.of(1,30),LocalTime.of(3,30),zone));assertTrue(AvailabilityIntervals.unambiguous(LocalDate.of(2027,3,14),LocalTime.of(3,30),LocalTime.of(4,0),zone));}
}
