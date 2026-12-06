package com.dentalclinic.clinic.scheduling;
import static com.dentalclinic.clinic.scheduling.ScheduleContracts.*;
import com.dentalclinic.casesheet.service.EntryException;
import java.util.*;
public final class ScheduleValidation {
 public static final int MAX_SESSIONS_PER_DAY = 5;
 private ScheduleValidation() {}
 public static List<Day> weekly(WeeklyInput input){
  return weekly(input,List.of());
 }
 public static List<Day> weekly(WeeklyInput input,List<Day> existing){
  if(input==null||input.days()==null||input.days().size()!=7)bad("Explicitly configure all seven days");
  Set<java.time.DayOfWeek> seen=new HashSet<>();List<Day> result=new ArrayList<>();
  for(Day d:input.days()){
   if(d==null||d.day()==null||!seen.add(d.day())||d.open()==null||d.sessions()==null)bad("Each day needs one explicit open or closed selection");
   if(d.open()==d.sessions().isEmpty())bad("Open days need sessions; closed days cannot have sessions");
   var sessions=new ArrayList<>(d.sessions());for(Session s:sessions){if(s==null)bad("Invalid session");range(s.start(),s.end());}
   sessions.sort(Comparator.comparing(Session::start));for(int i=1;i<sessions.size();i++)if(sessions.get(i).start().isBefore(sessions.get(i-1).end()))bad("Sessions must not overlap or duplicate");
   result.add(new Day(d.day(),d.open(),sessions));
   if(sessions.size()>MAX_SESSIONS_PER_DAY){
    var old=existing.stream().filter(v->v.day()==d.day()).findFirst().orElse(null);
    var prior=old==null?List.<Session>of():old.sessions().stream().sorted(Comparator.comparing(Session::start)).toList();
    if(old==null||!Objects.equals(old.open(),d.open())||!prior.equals(sessions))bad("A new or changed day supports at most five sessions; existing longer days must remain unchanged or be explicitly reduced");
   }
  }
  result.sort(Comparator.comparing(Day::day));return result;
 }
 public static void range(java.time.LocalTime start,java.time.LocalTime end){if(start==null||end==null||!start.isBefore(end)||start.getSecond()!=0||end.getSecond()!=0||start.getNano()!=0||end.getNano()!=0)bad("Use minute precision with start before end; overnight sessions are not supported");}
 public static void closure(ClosureInput c){if(c==null||c.date()==null||c.name()==null||c.name().isBlank()||c.name().length()>200||c.name().chars().anyMatch(Character::isISOControl)||c.fullDay()==null)bad("Date, name and closure type are required");if(c.fullDay()){if(c.start()!=null||c.end()!=null)bad("Full-day closure cannot contain times");}else range(c.start(),c.end());}
 private static void bad(String message){throw new EntryException(400,message);}
}
