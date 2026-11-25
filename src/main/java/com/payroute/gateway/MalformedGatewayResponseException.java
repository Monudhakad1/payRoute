package com.payroute.gateway;

/** The gateway answered, but not with something we can trust. Never read as success. */
public class MalformedGatewayResponseException extends RuntimeException {
    public MalformedGatewayResponseException(String message, Throwable cause) {
        super(message, cause);
    }
}
