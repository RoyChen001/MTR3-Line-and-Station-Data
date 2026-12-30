package com.stationdata.data;

import java.util.Objects;
import java.util.UUID;

/**
 * One scheduled train trip (列車スジ) inside a {@link DiagramRecord}.
 *
 * <p>Each trip specifies its real-world departure time (seconds from 00:00:00),
 * service type, direction, train length, and optional origin/destination station
 * bounds (allowing short-turn / partial-route destinations on the same line).
 */
public final class DiagramTrip {
    public static final int SECONDS_PER_DAY = 24 * 60 * 60;

    public final String tripId;
    public final String trainNumber;
    public final String serviceId;
    public final boolean isUp;
    public final int carCount;
    public final long originStationId;
    public final long destinationStationId;
    public final int departureSeconds;
    public final String customDestination;
    public final String patternGroupId;
    public final String turnaroundToTripId;

    public DiagramTrip(String tripId,
                       String trainNumber,
                       String serviceId,
                       boolean isUp,
                       int carCount,
                       long originStationId,
                       long destinationStationId,
                       int departureSeconds,
                       String customDestination,
                       String patternGroupId) {
        this(tripId, trainNumber, serviceId, isUp, carCount, originStationId,
                destinationStationId, departureSeconds, customDestination, patternGroupId, "");
    }

    public DiagramTrip(String tripId,
                       String trainNumber,
                       String serviceId,
                       boolean isUp,
                       int carCount,
                       long originStationId,
                       long destinationStationId,
                       int departureSeconds,
                       String customDestination,
                       String patternGroupId,
                       String turnaroundToTripId) {
        final String cid = clean(tripId);
        this.tripId = cid.isEmpty() ? newTripId() : cid;
        this.trainNumber = clean(trainNumber);
        this.serviceId = clean(serviceId);
        this.isUp = isUp;
        this.carCount = Math.max(0, carCount);
        this.originStationId = originStationId;
        this.destinationStationId = destinationStationId;
        this.departureSeconds = normalizeSeconds(departureSeconds);
        this.customDestination = clean(customDestination);
        this.patternGroupId = clean(patternGroupId);
        this.turnaroundToTripId = clean(turnaroundToTripId);
    }

    public static String newTripId() {
        return "trp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    public static int normalizeSeconds(int raw) {
        int s = raw % SECONDS_PER_DAY;
        if (s < 0) s += SECONDS_PER_DAY;
        return s;
    }

    /**
     * Canonical grouping key for MTR Route & Depot mapping:
     * trips sharing this key have identical service type, direction, car count, and origin/destination range.
     */
    public String dispatchKey() {
        return serviceId + "|" + (isUp ? "UP" : "DOWN") + "|" + carCount
                + "|" + originStationId + "|" + destinationStationId
                + "|" + customDestination;
    }

    public static String formatTimeHHMM(int seconds) {
        final int s = normalizeSeconds(seconds);
        final int h = s / 3600;
        final int m = (s % 3600) / 60;
        return String.format("%02d:%02d", h, m);
    }

    public static String formatTimeHHMMSS(int seconds) {
        final int s = normalizeSeconds(seconds);
        final int h = s / 3600;
        final int m = (s % 3600) / 60;
        final int sec = s % 60;
        return sec == 0
                ? String.format("%02d:%02d", h, m)
                : String.format("%02d:%02d:%02d", h, m, sec);
    }

    /** Parses "HH:MM", "HH:MM:SS", or "HHMM" into seconds from midnight; returns -1 on invalid input. */
    public static int parseTimeSeconds(String raw) {
        if (raw == null || raw.isBlank()) return -1;
        final String t = raw.trim().replace('：', ':');
        try {
            if (t.contains(":")) {
                final String[] parts = t.split(":");
                if (parts.length < 2 || parts.length > 3) return -1;
                final int h = Integer.parseInt(parts[0].trim());
                final int m = Integer.parseInt(parts[1].trim());
                final int s = parts.length == 3 ? Integer.parseInt(parts[2].trim()) : 0;
                if (h < 0 || h > 23 || m < 0 || m > 59 || s < 0 || s > 59) return -1;
                return h * 3600 + m * 60 + s;
            }
            if (t.length() == 4) {
                final int h = Integer.parseInt(t.substring(0, 2));
                final int m = Integer.parseInt(t.substring(2, 4));
                if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
                return h * 3600 + m * 60;
            }
        } catch (NumberFormatException ignored) {
        }
        return -1;
    }

    private static String clean(String v) {
        return v == null ? "" : v.trim();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DiagramTrip that)) return false;
        return isUp == that.isUp
                && carCount == that.carCount
                && originStationId == that.originStationId
                && destinationStationId == that.destinationStationId
                && departureSeconds == that.departureSeconds
                && tripId.equals(that.tripId)
                && trainNumber.equals(that.trainNumber)
                && serviceId.equals(that.serviceId)
                && customDestination.equals(that.customDestination)
                && patternGroupId.equals(that.patternGroupId)
                && turnaroundToTripId.equals(that.turnaroundToTripId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tripId, trainNumber, serviceId, isUp, carCount,
                originStationId, destinationStationId, departureSeconds, customDestination,
                patternGroupId, turnaroundToTripId);
    }
}
