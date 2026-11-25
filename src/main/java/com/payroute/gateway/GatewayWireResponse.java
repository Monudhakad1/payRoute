package com.payroute.gateway;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The gateway's JSON answer, before interpretation. Any field may be missing or wrong. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GatewayWireResponse(String reference, String gatewayTxnId, String status, String declineCode) {
}
