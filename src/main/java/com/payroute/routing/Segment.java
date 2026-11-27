package com.payroute.routing;

import java.util.List;

/**
 * A statistics bucket: (gateway, bank, method, amount band). {@code *} means "any". The
 * lineage runs from the most specific segment to the gateway-wide root, which is where a
 * sparse segment falls back to.
 */
public record Segment(String gateway, String bank, String paymentMethod, String amountBand) {

    public static final String ANY = "*";

    public static Segment leaf(String gateway, DecisionContext ctx) {
        return new Segment(gateway, ctx.bank(), ctx.paymentMethod(), ctx.amountBand());
    }

    public static Segment leaf(String gateway, String bank, String method, String band) {
        return new Segment(gateway, bank, method, band);
    }

    /** Most specific first: (gw,bank,method,band), (gw,bank,method,*), (gw,bank,*,*), (gw,*,*,*). */
    public List<Segment> lineage() {
        return List.of(
                this,
                new Segment(gateway, bank, paymentMethod, ANY),
                new Segment(gateway, bank, ANY, ANY),
                new Segment(gateway, ANY, ANY, ANY));
    }

    public String key() {
        return "rs:" + gateway + "|" + bank + "|" + paymentMethod + "|" + amountBand;
    }
}
