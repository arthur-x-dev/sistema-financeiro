package com.fintrack.auth.infrastructure.ratelimit;

import io.github.bucket4j.TimeMeter;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/** O {@link Clock} da aplicação como relógio do Bucket4j. */
record RelogioDoBalde(Clock clock) implements TimeMeter {

    @Override
    public long currentTimeNanos() {
        Instant agora = clock.instant();
        return TimeUnit.SECONDS.toNanos(agora.getEpochSecond()) + agora.getNano();
    }

    @Override
    public boolean isWallClockBased() {
        return true;
    }
}
