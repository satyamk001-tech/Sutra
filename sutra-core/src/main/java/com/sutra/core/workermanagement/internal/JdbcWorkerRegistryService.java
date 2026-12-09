package com.sutra.core.workermanagement.internal;

import com.sutra.contracts.model.WorkerStatus;
import com.sutra.core.common.JsonbCodec;
import com.sutra.core.workermanagement.WorkerRegistryService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * JDBC-backed worker lifecycle management operating on the {@code workers} table.
 */
@Service
public class JdbcWorkerRegistryService implements WorkerRegistryService {

    private final JdbcClient jdbcClient;
    private final JsonbCodec jsonbCodec;
    private final Clock clock;

    public JdbcWorkerRegistryService(JdbcClient jdbcClient, JsonbCodec jsonbCodec, Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    @Transactional
    public UUID registerWorker(
            String workerName,
            String host,
            List<String> supportedTaskTypes,
            int maxConcurrency
    ) {
        if (workerName == null || workerName.isBlank()) {
            throw new IllegalArgumentException("workerName must not be null or blank");
        }
        if (supportedTaskTypes == null || supportedTaskTypes.isEmpty()) {
            throw new IllegalArgumentException("supportedTaskTypes must contain at least one task type");
        }
        if (maxConcurrency < 1) {
            throw new IllegalArgumentException("maxConcurrency must be >= 1, got: " + maxConcurrency);
        }

        UUID workerId = UUID.randomUUID();
        Instant now = clock.instant();
        List<String> normalizedTypes = supportedTaskTypes.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
        if (normalizedTypes.isEmpty()) {
            throw new IllegalArgumentException("supportedTaskTypes must contain at least one non-blank task type");
        }

        jdbcClient.sql("""
                        INSERT INTO workers (
                            id,
                            worker_name,
                            host,
                            supported_task_types,
                            max_concurrency,
                            status,
                            registered_at,
                            last_heartbeat_at,
                            metadata
                        ) VALUES (
                            :id,
                            :workerName,
                            :host,
                            :supportedTaskTypes,
                            :maxConcurrency,
                            :status,
                            :registeredAt,
                            :lastHeartbeatAt,
                            :metadata
                        )
                        """)
                .param("id", workerId)
                .param("workerName", workerName.trim())
                .param("host", host != null ? host.trim() : null, Types.VARCHAR)
                .param("supportedTaskTypes", jsonbCodec.toPgJsonb(normalizedTypes))
                .param("maxConcurrency", maxConcurrency)
                .param("status", WorkerStatus.ACTIVE.name())
                .param("registeredAt", Timestamp.from(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("lastHeartbeatAt", Timestamp.from(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("metadata", jsonbCodec.toPgJsonb(Map.of()))
                .update();

        return workerId;
    }

    @Override
    @Transactional
    public void recordHeartbeat(UUID workerId) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        jdbcClient.sql("""
                        UPDATE workers
                        SET last_heartbeat_at = clock_timestamp()
                        WHERE id = :workerId
                          AND status IN ('ACTIVE', 'DRAINING')
                        """)
                .param("workerId", workerId)
                .update();
    }

    @Override
    @Transactional
    public void markDraining(UUID workerId) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        jdbcClient.sql("""
                        UPDATE workers
                        SET status = 'DRAINING',
                            last_heartbeat_at = clock_timestamp()
                        WHERE id = :workerId
                          AND status = 'ACTIVE'
                        """)
                .param("workerId", workerId)
                .update();
    }

    @Override
    @Transactional
    public void markStopped(UUID workerId) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        jdbcClient.sql("""
                        UPDATE workers
                        SET status = 'STOPPED',
                            stopped_at = clock_timestamp()
                        WHERE id = :workerId
                          AND status IN ('ACTIVE', 'DRAINING')
                        """)
                .param("workerId", workerId)
                .update();
    }

    @Override
    @Transactional
    public int reapDeadWorkers(Duration staleThreshold) {
        Objects.requireNonNull(staleThreshold, "staleThreshold must not be null");
        if (staleThreshold.isNegative() || staleThreshold.isZero()) {
            throw new IllegalArgumentException("staleThreshold must be positive");
        }
        double thresholdSeconds = staleThreshold.toMillis() / 1000.0;
        return jdbcClient.sql("""
                        UPDATE workers
                        SET status = 'DEAD'
                        WHERE status IN ('ACTIVE', 'DRAINING')
                          AND last_heartbeat_at < clock_timestamp() - (:thresholdSeconds * INTERVAL '1 second')
                        """)
                .param("thresholdSeconds", thresholdSeconds)
                .update();
    }
}
