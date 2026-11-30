package com.autoservice.model;

import java.time.Instant;

public record ServiceSlot(int post, Instant start, Instant end) {

    public boolean overlaps(Instant otherStart, Instant otherEnd) {
        return start.isBefore(otherEnd) && otherStart.isBefore(end);
    }
}
