package com.dentalclinic.clinic.scheduling;
import java.time.*;
import java.util.*;
public class ScheduleContracts {
 public record Session(LocalTime start,LocalTime end) {}
 public record Day(DayOfWeek day,Boolean open,List<Session> sessions) {}
 public record WeeklyInput(List<Day> days) {}
 public record Weekly(UUID clinicId,String timezone,boolean configured,long version,List<Day> days) {}
 public record ClosureInput(UUID id,LocalDate date,String name,Boolean fullDay,LocalTime start,LocalTime end) {}
 public record Closure(UUID id,UUID clinicId,LocalDate date,String name,boolean fullDay,LocalTime start,LocalTime end,long version,boolean removed) {}
 public record ClosurePage(List<Closure> content,int page,int size,long totalElements,int totalPages) {}
}
