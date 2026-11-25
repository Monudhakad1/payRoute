package com.payroute.payment;

import java.time.Instant;

record PollTarget(long paymentId, long attemptId, String gateway, String reference, Instant attemptCreatedAt,
                  int pollCount) {
}
