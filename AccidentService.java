package com.accident.alert.service;

import com.accident.alert.dto.AccidentReportRequest;
import com.accident.alert.dto.DriverResponseRequest;
import com.accident.alert.entity.Accident;
import com.accident.alert.entity.Accident.AccidentSeverity;
import com.accident.alert.entity.Accident.AccidentStatus;
import com.accident.alert.entity.Driver;
import com.accident.alert.repository.AccidentRepository;
import com.accident.alert.repository.DriverRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Accident Service
 *
 * COMPLETE FLOW:
 *
 * ┌─────────────────────────────────────────────────────────────────┐
 * │  Sensor detects crash → POST /api/accident/report               │
 * │                                                                 │
 * │  Severity = HIGH?                                               │
 * │    YES → Skip confirmation → SMS + Email + Ambulance Call       │
 * │    NO  → Ask driver "Are you OK?" (up to 3 times)               │
 * │                                                                 │
 * │          Driver says "I AM OK"?                                 │
 * │            YES → Send SMS + Email (info only, NO ambulance)     │
 * │            NO  → Send SMS + Email + Ambulance Call              │
 * │                                                                 │
 * │          No response after 3 attempts?                          │
 * │            → Send SMS + Email + Ambulance Call                  │
 * └─────────────────────────────────────────────────────────────────┘
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccidentService {

    private final AccidentRepository accidentRepository;
    private final DriverRepository driverRepository;
    private final AccidentSeverityService severityService;
    private final AlertService alertService;

    @Value("${accident.confirmation.attempts:3}")
    private int maxConfirmationAttempts;

    // ================================================================
    //  1. REPORT ACCIDENT
    // ================================================================

    /**
     * Report a new accident detected by mobile/IoT sensors.
     * This is the main entry point when a crash is detected.
     */
    @Transactional
    public Accident reportAccident(AccidentReportRequest request) {
        log.info("🔴 Accident reported for Driver ID: {} | Impact: {} m/s²",
                request.getDriverId(), request.getImpactMagnitude());

        // Validate driver exists
        Driver driver = driverRepository.findById(request.getDriverId())
                .orElseThrow(() -> new RuntimeException("Driver not found: " + request.getDriverId()));

        // Calculate impact (use provided value, or recompute from raw sensor data)
        double impact = request.getImpactMagnitude();
        if (impact <= 0 && request.getAccelerometerX() != null) {
            impact = severityService.computeImpactMagnitude(
                    request.getAccelerometerX(),
                    request.getAccelerometerY(),
                    request.getAccelerometerZ()
            );
        }

        // Determine severity
        AccidentSeverity severity = severityService.calculateSeverity(impact);
        log.info("   Severity calculated: {} (impact={})", severity, impact);

        // Build and save accident record
        Accident accident = Accident.builder()
                .driver(driver)
                .accelerometerX(request.getAccelerometerX())
                .accelerometerY(request.getAccelerometerY())
                .accelerometerZ(request.getAccelerometerZ())
                .gyroscopeX(request.getGyroscopeX())
                .gyroscopeY(request.getGyroscopeY())
                .gyroscopeZ(request.getGyroscopeZ())
                .impactMagnitude(impact)
                .severity(severity)
                .latitude(request.getLatitude())
                .longitude(request.getLongitude())
                .locationAddress(request.getLocationAddress())
                .status(AccidentStatus.DETECTED)
                .confirmationAttempts(0)
                .driverResponded(false)
                .alertSent(false)
                .build();

        accident = accidentRepository.save(accident);

        // ---- SEVERITY DECISION LOGIC ----
        if (severityService.requiresImmediateAlert(severity)) {
            // HIGH severity → no driver confirmation → full emergency alert
            log.warn("⚡ HIGH severity! Skipping confirmation → SMS + Email + Ambulance Call.");
            triggerFullEmergencyAlert(accident);
        } else {
            // LOW / MEDIUM → ask driver "Are you OK?" first
            accident.setStatus(AccidentStatus.CONFIRMING);
            accident = accidentRepository.save(accident);
            log.info("🔔 Accident ID {} → Asking driver 'Are you OK?' (max {} attempts)",
                    accident.getId(), maxConfirmationAttempts);
        }

        return accident;
    }

    // ================================================================
    //  2. DRIVER RESPONSE — "Are you OK?"
    // ================================================================

    /**
     * Process driver's response to the "Are you OK?" prompt.
     *
     * ✅ Driver says "I AM OK" (driverIsOk = true):
     *      → Send SMS + Email with accident info to all contacts
     *      → DO NOT call ambulance (driver is safe)
     *      → Status = DRIVER_OK
     *
     * ❌ Driver says "I NEED HELP" (driverIsOk = false):
     *      → Send SMS + Email + call Ambulance immediately
     *      → Status = ALERT_SENT
     *
     * ⏰ No response after 3 attempts (mobile sends driverIsOk = false each timeout):
     *      → After 3rd attempt → Send SMS + Email + call Ambulance
     *      → Status = ALERT_SENT
     */
    @Transactional
    public Accident processDriverResponse(DriverResponseRequest request) {
        Accident accident = accidentRepository.findById(request.getAccidentId())
                .orElseThrow(() -> new RuntimeException("Accident not found: " + request.getAccidentId()));

        // Guard: only process if still in confirmation phase
        if (accident.getStatus() != AccidentStatus.CONFIRMING) {
            log.warn("Driver response ignored. Accident {} already in status: {}",
                    accident.getId(), accident.getStatus());
            return accident;
        }

        int attempts = accident.getConfirmationAttempts() + 1;
        accident.setConfirmationAttempts(attempts);

        if (Boolean.TRUE.equals(request.getDriverIsOk())) {
            // ✅ DRIVER IS OK → Info alert only, NO ambulance call
            log.info("✅ Driver confirmed OK on attempt {}/{} for Accident ID: {}",
                    attempts, maxConfirmationAttempts, accident.getId());

            accident.setDriverResponded(true);
            accident.setStatus(AccidentStatus.DRIVER_OK);
            accident.setResolvedAt(LocalDateTime.now());
            accident.setNotes("Driver confirmed OK after " + attempts + " prompt(s). Info alert sent.");
            accident = accidentRepository.save(accident);

            // Send SMS + Email with accident info ONLY — no ambulance call
            alertService.sendInfoAlertOnly(accident);

        } else if (attempts >= maxConfirmationAttempts) {
            // ❌ NO RESPONSE after 3 attempts → full emergency alert
            log.warn("❌ No driver response after {}/{} attempts for Accident ID: {}. Triggering full alert!",
                    attempts, maxConfirmationAttempts, accident.getId());
            accident.setNotes("No driver response after " + maxConfirmationAttempts + " attempts.");
            accident = accidentRepository.save(accident);
            triggerFullEmergencyAlert(accident);

        } else {
            // 🔄 Still within attempts — keep asking
            log.info("🔄 Attempt {}/{} — Still waiting for driver response. Accident ID: {}",
                    attempts, maxConfirmationAttempts, accident.getId());
            accident.setNotes("Waiting for driver response. Attempt " + attempts
                    + " of " + maxConfirmationAttempts + ".");
            accident = accidentRepository.save(accident);
        }

        return accident;
    }

    // ================================================================
    //  3. ALERT TRIGGERS (internal)
    // ================================================================

    /**
     * FULL EMERGENCY ALERT:
     * → SMS + Email to contacts + Ambulance auto-call
     *
     * Used when:
     *   - HIGH severity detected
     *   - Driver doesn't respond after 3 prompts
     *   - Driver explicitly says "I need help"
     */
    @Transactional
    public Accident triggerFullEmergencyAlert(Accident accident) {
        log.warn("🚨 Triggering FULL EMERGENCY ALERT for Accident ID: {}", accident.getId());

        accident.setStatus(AccidentStatus.CONFIRMED);
        accident = accidentRepository.save(accident);

        // SMS + Email + Ambulance Call
        alertService.sendFullEmergencyAlert(accident);

        accident.setAlertSent(true);
        accident.setAlertSentAt(LocalDateTime.now());
        accident.setStatus(AccidentStatus.ALERT_SENT);
        accident.setResolvedAt(LocalDateTime.now());

        return accidentRepository.save(accident);
    }

    // ================================================================
    //  4. QUERIES
    // ================================================================

    public Accident getAccidentById(Long id) {
        return accidentRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Accident not found: " + id));
    }

    public List<Accident> getAccidentHistoryByDriver(Long driverId) {
        if (!driverRepository.existsById(driverId)) {
            throw new RuntimeException("Driver not found: " + driverId);
        }
        return accidentRepository.findByDriverIdOrderByDetectedAtDesc(driverId);
    }

    public List<Accident> getAllAccidents() {
        return accidentRepository.findAll();
    }

    public List<Accident> getUnresolvedAccidents() {
        return accidentRepository.findUnresolvedAccidents();
    }

    public List<Accident> getConfirmedAccidents() {
        return accidentRepository.findByAlertSentTrue();
    }
}