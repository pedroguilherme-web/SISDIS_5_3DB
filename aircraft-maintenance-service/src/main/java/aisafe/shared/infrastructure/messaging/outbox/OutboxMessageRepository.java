package aisafe.shared.infrastructure.messaging.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface OutboxMessageRepository extends JpaRepository<OutboxMessage, Long> {

    List<OutboxMessage> findTop100ByPublishedAtIsNullOrderBySequenceNumberAsc();

    List<OutboxMessage> findTop100BySourceInstanceAndPublishedAtIsNullOrderBySequenceNumberAsc(String sourceInstance);

    long countByPublishedAtIsNull();

    @Modifying
    @Query("delete from OutboxMessage m where m.publishedAt is not null and m.publishedAt < :before")
    int deletePublishedBefore(@Param("before") Instant before);
}
