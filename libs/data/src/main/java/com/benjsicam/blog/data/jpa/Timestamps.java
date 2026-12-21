package com.benjsicam.blog.data.jpa;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * The timestamps of records: to the millisecond, as the gateway and the web app read them, and
 * written as ISO-8601 UTC strings with milliseconds ({@code 2026-12-21T10:15:30.120Z}), as
 * JavaScript's {@code toISOString} writes them.
 */
public final class Timestamps {

    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private static volatile Clock clock = Clock.systemUTC();

    private Timestamps() {}

    /** The current time, to the millisecond. */
    public static Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    public static String format(Instant instant) {
        return FORMAT.format(instant);
    }

    /** For tests: the clock that {@link #now()} reads. */
    static void useClock(Clock testClock) {
        clock = testClock;
    }
}
