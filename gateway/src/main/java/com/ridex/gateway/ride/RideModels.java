package com.ridex.gateway.ride;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class RideModels {
    private RideModels() {}
    public record Location(@NotNull Double latitude,@NotNull Double longitude) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void reject(String name,Object value){throw new IllegalArgumentException("unknown location field: "+name);}
    }
    public record EstimateRequest(@NotBlank String category,@NotNull @Valid Location pickup,
                                  @NotNull @Valid Location destination) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void reject(String name,Object value){throw new IllegalArgumentException("unknown estimate field: "+name);}
    }
    public record RideRequest(@NotBlank String category,@NotNull @Valid Location pickup,
                              @NotNull @Valid Location destination) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void reject(String name,Object value){throw new IllegalArgumentException("unknown ride field: "+name);}
    }
    public record CancelRequest(@NotBlank @Size(max=500) String reason,@NotNull Long expectedVersion) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void reject(String name,Object value){throw new IllegalArgumentException("unknown cancellation field: "+name);}
    }
    public record FareBreakdown(long baseFare,long distanceFare,long timeFare,long bookingFee,long tax,
                                long surgeAmount,long waitingFee,long discount,long totalEstimatedFare) {}
    public record EstimateView(UUID estimateId,String currency,String vehicleCategory,long estimatedDistanceMeters,
                               long estimatedDurationSeconds,FareBreakdown fare,String pricingVersion,
                               OffsetDateTime expiresAt,boolean estimate) {}
    public record RideView(UUID id,UUID passengerId,String vehicleCategory,Location pickup,Location destination,
                           String status,EstimateView estimate,long cancellationFee,String cancellationActor,
                           String cancellationReason,OffsetDateTime cancelledAt,OffsetDateTime createdAt,
                           OffsetDateTime updatedAt,long version,String correlationId) {}
    public record Page<T>(List<T> items,Pagination page) {}
    public record Pagination(int page,int size,long totalElements,long totalPages) {}
    public record AuditView(UUID id,UUID rideId,UUID actorId,String action,String fromStatus,String toStatus,
                            String reason,String correlationId,OffsetDateTime createdAt) {}
}
