package com.dentalclinic.doctor.unavailability;

import java.time.*;
import java.util.*;

public final class UnavailabilityContracts {
    private UnavailabilityContracts() {}
    public enum Type { FULL_DAY, MULTI_DAY, PARTIAL_DAY }
    public enum Status { ACTIVE, CANCELLED }
    public record Proposal(Type type, LocalDate startDate, LocalDate endDate,
                           LocalTime startTime, LocalTime endTime, String reason) {}
    public record Save(Proposal proposal, UUID previewId, boolean acknowledgeImpact) {}
    public record PreviewRequest(Proposal proposal, UUID recordId, Long version) {}
    public record Cancel(String reason) {}
    public record Visit(UUID appointmentId, String appointmentNumber, LocalDate date,
                        LocalTime startTime, LocalTime endTime, String status) {}
    public record Preview(UUID previewId, Instant expiresAt, List<Visit> appointments,
                          boolean acknowledgementRequired) {}
    public record Record(UUID id, UUID clinicId, UUID doctorId, Type type,
                         LocalDate startDate, LocalDate endDate, LocalTime startTime, LocalTime endTime,
                         String reason, Status status, long version, UUID createdBy, Instant createdAt,
                         UUID updatedBy, Instant updatedAt, String cancellationReason, UUID cancelledBy,
                         Instant cancelledAt, LocalDateTime effectiveFrom, LocalDateTime effectiveUntil,
                         String classification, String timezone) {}
    public record Page(List<Record> content, int page, int size, long totalElements, int totalPages) {}
}
