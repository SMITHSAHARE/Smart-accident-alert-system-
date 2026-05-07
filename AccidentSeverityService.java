package com.accident.alert.service;

import com.accident.alert.entity.Accident.AccidentSeverity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Accident Severity Calculator Service
 *
 * Determines accident severity from sensor impact magnitude.
 * Thresholds are configurable in application.properties.
 *
 * Impact Magnitude = sqrt(ax² + ay² + az²)  [in m/s² or G-force]
 *
 * LOW    → impact < threshold.low   → Ask driver 3 times "Are you OK?"
 * MEDIUM → impact 5–15              → Ask driver with shorter timeout
 * HIGH   → impact > threshold.high  → SKIP confirmation, alert immediately
 */
@Service
public class AccidentSeverityService {

    @Value("${accident.threshold.low:5.0}")
    private double lowThreshold;

    @Value("${accident.threshold.high:15.0}")
    private double highThreshold;

    /**
     * Calculate severity from impact magnitude
     */
    public AccidentSeverity calculateSeverity(double impactMagnitude) {
        if (impactMagnitude >= highThreshold) {
            return AccidentSeverity.HIGH;
        } else if (impactMagnitude >= lowThreshold) {
            return AccidentSeverity.MEDIUM;
        } else {
            return AccidentSeverity.LOW;
        }
    }

    /**
     * Check if impact is high severity → skip driver confirmation
     */
    public boolean requiresImmediateAlert(AccidentSeverity severity) {
        return severity == AccidentSeverity.HIGH;
    }

    /**
     * Compute impact magnitude from raw accelerometer readings
     * Formula: |a| = sqrt(ax² + ay² + az²)
     * Used as fallback if mobile app didn't compute it
     */
    public double computeImpactMagnitude(Double ax, Double ay, Double az) {
        if (ax == null || ay == null || az == null) return 0.0;
        return Math.sqrt(ax * ax + ay * ay + az * az);
    }

    /**
     * Get confirmation timeout in seconds based on severity
     * HIGH → no confirmation needed
     * MEDIUM → 15 seconds per attempt
     * LOW → 30 seconds per attempt
     */
    public int getConfirmationTimeoutSeconds(AccidentSeverity severity) {
        return switch (severity) {
            case HIGH -> 0;     // No confirmation - immediate
            case MEDIUM -> 15;  // 15 sec per "Are you OK?" prompt
            case LOW -> 30;     // 30 sec per "Are you OK?" prompt
        };
    }
}
