package com.dentalclinic.performed;
import java.time.LocalDateTime;
import java.util.UUID;
public class PerformedContracts {
 public record Draft(UUID id,UUID procedureId,UUID treatmentPlanItemId,String anatomicalScope,String anatomicalSite,LocalDateTime performedAt,String clinicalNotes) {}
 public record Correction(String reason) {}
 public record Row(UUID id,UUID clinicId,UUID patientId,UUID consultationId,UUID procedureId,String procedureName,String procedureCode,UUID treatmentPlanItemId,String anatomicalScope,String anatomicalSite,LocalDateTime performedAt,UUID doctorId,String doctorName,String clinicalNotes,String status,long version,LocalDateTime createdAt,LocalDateTime updatedAt,String errorReason,LocalDateTime errorAt) {}
 public record Page(java.util.List<Row> content,int page,int size,long totalElements,int totalPages) {}
}
