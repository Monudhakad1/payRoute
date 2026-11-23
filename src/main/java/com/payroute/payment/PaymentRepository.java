package com.payroute.payment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Package-private: no other module touches payment entities. */
interface PaymentRepository extends JpaRepository<Payment, Long> {

    @Query(value = """
            SELECT id FROM payments
            WHERE status = 'PENDING' AND next_poll_at <= :now
            ORDER BY next_poll_at
            LIMIT :batch
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Long> lockDueForPoll(@Param("now") Instant now, @Param("batch") int batch);

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("update Payment p set p.nextPollAt = :until, p.version = p.version + 1 where p.id in :ids")
    int leasePoll(@Param("ids") List<Long> ids, @Param("until") Instant until);

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    Optional<Payment> findByPublicId(String publicId);

    @Query("select p.id from Payment p where p.status = :status and p.nextPollAt <= :now order by p.nextPollAt")
    List<Long> findDueForPoll(@Param("status") PaymentStatus status, @Param("now") Instant now,
                              org.springframework.data.domain.Pageable page);

    @Query("select p.id from Payment p where p.status = :status and p.updatedAt < :before order by p.updatedAt")
    List<Long> findStuck(@Param("status") PaymentStatus status, @Param("before") Instant before,
                         org.springframework.data.domain.Pageable page);
}
