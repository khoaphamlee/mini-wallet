package com.khoaphamlee.wallet.outbox.infra;

import com.khoaphamlee.wallet.outbox.domain.OutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Locks the oldest waiting events until the transaction ends. {@code SKIP LOCKED} leaves out events
     * that another instance is publishing right now, instead of waiting for them.
     */
    @Query(nativeQuery = true, value = """
            SELECT * FROM outbox_events
            WHERE status = 'NEW'
            ORDER BY created_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """)
    List<OutboxEvent> findNewForUpdate(@Param("limit") int limit);
}
