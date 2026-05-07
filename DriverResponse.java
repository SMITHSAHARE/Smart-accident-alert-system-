package com.accident.alert.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

    /**
     * Driver Response DTO
     * Returned after registration or profile fetch.
     * Never exposes sensitive internal fields.
     */
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public class DriverResponse {

        private Long id;
        private String name;
        private String email;
        private String phone;
        private String deviceId;
        private String vehicleNumber;
        private String bloodGroup;
        private Boolean isActive;
        private LocalDateTime registeredAt;
    }


