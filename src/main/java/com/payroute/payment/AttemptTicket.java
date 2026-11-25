package com.payroute.payment;

import com.payroute.gateway.ChargeRequest;

/** An attempt row that exists in the database, ready for its gateway call. */
record AttemptTicket(long attemptId, long paymentId, String gateway, ChargeRequest chargeRequest) {
}
