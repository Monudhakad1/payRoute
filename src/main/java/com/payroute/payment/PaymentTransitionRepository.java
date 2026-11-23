package com.payroute.payment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

interface PaymentTransitionRepository extends JpaRepository<PaymentTransition, Long> {

    @Query("select coalesce(max(t.seq), 0) from PaymentTransition t where t.paymentId = :paymentId")
    int maxSeq(long paymentId);

    List<PaymentTransition> findByPaymentIdOrderBySeq(long paymentId);
}
