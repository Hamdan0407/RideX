package com.ridex.gateway.driver;
import jakarta.validation.constraints.*; import java.util.UUID;
public final class DriverModels { private DriverModels(){}
 public record ApplicationRequest(@NotBlank @Size(max=160) String legalName){}
 public record ProfileRequest(@NotBlank @Size(max=160) String legalName,@NotNull @PositiveOrZero Long expectedVersion){}
 public record DocumentRequest(@NotBlank String documentType,@NotBlank @Size(max=300) String storageKey,@NotBlank @Size(max=100) String mimeType,@Positive @Max(10485760) long fileSize,java.time.LocalDate expiryDate){}
 public record VehicleRequest(@NotBlank String category,@NotBlank @Size(max=40) String registrationNumber,@Size(max=80) String brand,@Size(max=80) String model,@Size(max=40) String color,@Min(1900) @Max(2100) Integer manufacturingYear,@Positive @Max(20) Integer seatingCapacity){}
 public record ReviewRequest(@NotBlank @Size(max=500) String reason){}
 public record DriverView(UUID id,UUID userId,String legalName,String status,long version){}
 public record VehicleView(UUID id,UUID driverId,String category,String registrationNumber,String status){}
}
