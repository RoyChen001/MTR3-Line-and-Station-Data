package com.stationdata.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Repeating timetable cycle template (周期排班模板 / パターンダイヤ), e.g.:
 * "07:00 - 09:00 every 15 min: +00m Express (Tokyo), +04m Local (Shinagawa), +09m Rapid (Shinjuku)".
 *
 * <p>Expands into independent {@link DiagramTrip} instances so individual departures can still be
 * customized afterward without breaking the rest of the cycle.
 */
public final class DiagramPattern {

    public static final class PatternSlot {
        public final int offsetSeconds;
        public final String serviceId;
        public final boolean isUp;
        public final int carCount;
        public final long originStationId;
        public final long destinationStationId;
        public final String customDestination;
        public final String trainNumberPrefix;
        public final int startNumber;
        public final int numberStep;

        public PatternSlot(int offsetSeconds,
                           String serviceId,
                           boolean isUp,
                           int carCount,
                           long originStationId,
                           long destinationStationId,
                           String customDestination,
                           String trainNumberPrefix,
                           int startNumber,
                           int numberStep) {
            this.offsetSeconds = Math.max(0, offsetSeconds);
            this.serviceId = serviceId == null ? "" : serviceId.trim();
            this.isUp = isUp;
            this.carCount = Math.max(0, carCount);
            this.originStationId = originStationId;
            this.destinationStationId = destinationStationId;
            this.customDestination = customDestination == null ? "" : customDestination.trim();
            this.trainNumberPrefix = trainNumberPrefix == null ? "" : trainNumberPrefix.trim();
            this.startNumber = Math.max(0, startNumber);
            this.numberStep = numberStep == 0 ? 2 : numberStep;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PatternSlot that)) return false;
            return offsetSeconds == that.offsetSeconds
                    && isUp == that.isUp
                    && carCount == that.carCount
                    && originStationId == that.originStationId
                    && destinationStationId == that.destinationStationId
                    && startNumber == that.startNumber
                    && numberStep == that.numberStep
                    && serviceId.equals(that.serviceId)
                    && customDestination.equals(that.customDestination)
                    && trainNumberPrefix.equals(that.trainNumberPrefix);
        }

        @Override
        public int hashCode() {
            return Objects.hash(offsetSeconds, serviceId, isUp, carCount, originStationId,
                    destinationStationId, customDestination, trainNumberPrefix, startNumber, numberStep);
        }
    }

    public static final String MODE_OFFSET = "OFFSET";
    public static final String MODE_SEQUENCE = "SEQUENCE";

    public final String patternId;
    public final String name;
    public final String mode;
    public final boolean isUp;
    public final int startSeconds;
    public final int endSeconds;
    public final int intervalSeconds;
    public final List<PatternSlot> slots;

    public DiagramPattern(String patternId,
                          String name,
                          int startSeconds,
                          int endSeconds,
                          int intervalSeconds,
                          List<PatternSlot> slots) {
        this(patternId, name, MODE_OFFSET, false, startSeconds, endSeconds, intervalSeconds, slots);
    }

    public DiagramPattern(String patternId,
                          String name,
                          String mode,
                          int startSeconds,
                          int endSeconds,
                          int intervalSeconds,
                          List<PatternSlot> slots) {
        this(patternId, name, mode, inferIsUp(slots), startSeconds, endSeconds, intervalSeconds, slots);
    }

    public DiagramPattern(String patternId,
                          String name,
                          String mode,
                          boolean isUp,
                          int startSeconds,
                          int endSeconds,
                          int intervalSeconds,
                          List<PatternSlot> slots) {
        final String pid = patternId == null ? "" : patternId.trim();
        this.patternId = pid.isEmpty() ? newPatternId() : pid;
        this.startSeconds = DiagramTrip.normalizeSeconds(startSeconds);
        this.endSeconds = DiagramTrip.normalizeSeconds(endSeconds);
        final String rangeName = DiagramTrip.formatTimeHHMM(this.startSeconds)
                + "-" + DiagramTrip.formatTimeHHMM(this.endSeconds);
        this.name = (name == null || name.isBlank()) ? rangeName : name.trim();
        this.mode = MODE_SEQUENCE.equalsIgnoreCase(mode == null ? "" : mode.trim())
                ? MODE_SEQUENCE : MODE_OFFSET;
        this.isUp = isUp;
        this.intervalSeconds = Math.max(10, intervalSeconds);

        final List<PatternSlot> copy = new ArrayList<>();
        if (slots != null) {
            for (PatternSlot s : slots) {
                if (s != null) copy.add(s);
            }
        }
        this.slots = Collections.unmodifiableList(copy);
    }

    private static boolean inferIsUp(List<PatternSlot> slots) {
        if (slots != null) {
            for (PatternSlot s : slots) {
                if (s != null) return s.isUp;
            }
        }
        return false;
    }

    /** Formats a duration/offset in seconds as {@code M:SS} (e.g. {@code 0:00}, {@code 3:30}, {@code 20:00}). */
    public static String formatOffsetMSS(int seconds) {
        final int s = Math.max(0, seconds);
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    /**
     * Parses an offset/interval string in {@code M:SS} (e.g. {@code 3:30}) or plain minutes (e.g. {@code 5})
     * into seconds. Returns {@code fallback} on invalid input.
     */
    public static int parseOffsetSeconds(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        final String t = raw.trim().replace('：', ':');
        try {
            if (t.contains(":")) {
                final String[] parts = t.split(":");
                if (parts.length != 2) return fallback;
                final int m = Integer.parseInt(parts[0].trim());
                final int s = Integer.parseInt(parts[1].trim());
                if (m < 0 || s < 0 || s > 59) return fallback;
                return m * 60 + s;
            }
            final int m = Integer.parseInt(t);
            return m >= 0 ? m * 60 : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public String displayRangeName() {
        return DiagramTrip.formatTimeHHMM(startSeconds) + "-" + DiagramTrip.formatTimeHHMM(endSeconds);
    }

    public static String newPatternId() {
        return "pat_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    /**
     * Expands this repeating cycle template into independent {@link DiagramTrip} instances.
     * Supports windows where {@code endSeconds >= startSeconds} (inclusive of endSeconds).
     */
    public List<DiagramTrip> expandToTrips() {
        if (slots.isEmpty() || intervalSeconds <= 0) {
            return Collections.emptyList();
        }
        final int effectiveEnd = endSeconds >= startSeconds ? endSeconds : startSeconds;
        final List<DiagramTrip> out = new ArrayList<>();

        if (MODE_SEQUENCE.equals(mode)) {
            int dep = startSeconds;
            int idx = 0;
            while (dep <= effectiveEnd && dep < DiagramTrip.SECONDS_PER_DAY && out.size() < 2000) {
                final PatternSlot slot = slots.get(idx % slots.size());
                final int cycleIdx = idx / slots.size();
                if (idx > 0) {
                    final int step = slot.offsetSeconds > 0
                            ? slot.offsetSeconds
                            : (intervalSeconds > 0 ? intervalSeconds : 60);
                    dep += step;
                    if (dep > effectiveEnd || dep >= DiagramTrip.SECONDS_PER_DAY) {
                        break;
                    }
                }
                final String trainNo = formatTrainNumber(slot, cycleIdx);
                out.add(new DiagramTrip(
                        DiagramTrip.newTripId(),
                        trainNo,
                        slot.serviceId,
                        slot.isUp,
                        slot.carCount,
                        slot.originStationId,
                        slot.destinationStationId,
                        dep,
                        slot.customDestination,
                        patternId
                ));
                idx++;
            }
            return out;
        }

        int cycleIdx = 0;
        for (int base = startSeconds; base <= effectiveEnd && out.size() < 2000; base += intervalSeconds) {
            for (PatternSlot slot : slots) {
                final int dep = base + slot.offsetSeconds;
                if (dep > effectiveEnd || dep >= DiagramTrip.SECONDS_PER_DAY) {
                    continue;
                }
                final String trainNo = formatTrainNumber(slot, cycleIdx);
                out.add(new DiagramTrip(
                        DiagramTrip.newTripId(),
                        trainNo,
                        slot.serviceId,
                        slot.isUp,
                        slot.carCount,
                        slot.originStationId,
                        slot.destinationStationId,
                        dep,
                        slot.customDestination,
                        patternId
                ));
            }
            cycleIdx++;
        }
        out.sort((a, b) -> Integer.compare(a.departureSeconds, b.departureSeconds));
        return out;
    }

    private static String formatTrainNumber(PatternSlot slot, int cycleIdx) {
        if (slot.trainNumberPrefix.isEmpty() && slot.startNumber <= 0) {
            return "";
        }
        if (slot.startNumber > 0) {
            final int num = slot.startNumber + cycleIdx * slot.numberStep;
            return slot.trainNumberPrefix.isEmpty()
                    ? String.valueOf(num)
                    : num + slot.trainNumberPrefix;
        }
        return slot.trainNumberPrefix + (cycleIdx + 1);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DiagramPattern that)) return false;
        return isUp == that.isUp
                && startSeconds == that.startSeconds
                && endSeconds == that.endSeconds
                && intervalSeconds == that.intervalSeconds
                && patternId.equals(that.patternId)
                && name.equals(that.name)
                && mode.equals(that.mode)
                && slots.equals(that.slots);
    }

    @Override
    public int hashCode() {
        return Objects.hash(patternId, name, mode, isUp, startSeconds, endSeconds, intervalSeconds, slots);
    }
}
