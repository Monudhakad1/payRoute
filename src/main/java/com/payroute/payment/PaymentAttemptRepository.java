package com.payroute.payment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, Long> {

    List<PaymentAttempt> findByPaymentIdOrderByAttemptNo(long paymentId);

    Optional<PaymentAttempt> findByReference(String reference);

    int countByPaymentId(long paymentId);

    Optional<PaymentAttempt> findFirstByPaymentIdOrderByAttemptNoDesc(long paymentId);
}
