package com.accident.alert.dto;

import javax.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Driver Response Request DTO
 * Used for: POST /api/accident/respond
 *
 * Mobile app sends this after asking driver "Are you OK?"
 *
 * Scenarios:
 *   driverIsOk = true  → Driver tapped "I am OK"  → accident cancelled
 *   driverIsOk = false → Driver tapped "I need help" OR confirmation timed out
 *                      → emergency alert triggered
 *
 * After 3 failed attempts (driverIsOk=false each time),
 * the system automatically sends the emergency alert.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class DriverResponseRequest {

    @NotNull(message = "Accident ID is required")
    private Long accidentId;

    @NotNull(message = "Driver response is required")
    private Boolean driverIsOk;
}