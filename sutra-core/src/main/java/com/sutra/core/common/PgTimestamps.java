package com.sutra.core.common;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Shared helpers for binding {@link Instant} values to PostgreSQL {@code TIMESTAMPTZ} parameters.
 */
public final class PgTimestamps {

    private PgTimestamps() {
    }

    /**
     * Converts an {@link Instant} to UTC {@link OffsetDateTime} (or {@code null}) required by pgjdbc
     * when binding {@code Types.TIMESTAMP_WITH_TIMEZONE}.
     */
    public static OffsetDateTime toUtc(Instant instant) {
        return instant != null ? OffsetDateTime.ofInstant(instant, ZoneOffset.UTC) : null;
    }
}
