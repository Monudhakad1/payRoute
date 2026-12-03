package com.payroute.agent;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * 48 scripted incidents: 8 for each root cause, with different gateways, banks, severities and
 * noise, all generated from fixed seeds so the eval is reproducible. The question never names
 * the cause; the evidence is only in what the tools return.
 */
final class ScriptedIncidents {

    record Incident(String id, String question, RootCause expected, String expectedGateway, String expectedBank,
                    InMemoryIncidentData data) {
    }

    static final List<String> GATEWAYS = List.of("gw_a", "gw_b", "gw_c");
    static final List<String> BANKS = List.of("HDFC", "ICICI", "SBI", "AXIS");
    static final int PER_CAUSE = 8;

    private static final List<String> QUESTIONS = List.of(
            "The success rate on the dashboard dropped in the last 15 minutes. What is going on?",
            "Merchants are complaining about failed payments. Investigate and tell me the root cause.",
            "We got paged for payment failures. What is the root cause?",
            "Is anything wrong with payments right now?",
            "Customers say checkout is failing more than usual. Find out why.",
            "Some payments look stuck or failed in the last half hour. What happened?",
            "On-call here: failure alerts fired a few minutes ago. Can you check?",
            "Payment conversion looks lower than usual. Is there an incident?");

    private static final Instant NOW = Instant.parse("2026-11-20T10:30:00Z");

    private ScriptedIncidents() {
    }

    static List<Incident> all() {
        var out = new ArrayList<Incident>();
        int n = 0;
        for (var cause : RootCause.values()) {
            for (int v = 0; v < PER_CAUSE; v++) {
                out.add(build(cause, v, new Random(1_000L * cause.ordinal() + v), n++));
            }
        }
        return out;
    }

    private static Incident build(RootCause cause, int variant, Random r, int index) {
        String gw = GATEWAYS.get(variant % 3);
        String bank = BANKS.get((variant + cause.ordinal()) % 4);
        var metrics = new TreeMap<String, AgentViews.GatewayMetrics>();
        var breakers = new ArrayList<AgentViews.BreakerStatus>();
        var failed = new ArrayList<AgentViews.FailedPayment>();

        for (String g : GATEWAYS) {
            boolean target = g.equals(gw);
            long attempts = 300 + r.nextInt(900);
            double success = 0.92 + r.nextDouble() * 0.04;
            double timeout = 0.002 + r.nextDouble() * 0.006;
            double error = 0.002 + r.nextDouble() * 0.006;
            long p99 = 350 + r.nextInt(600);
            String state = "CLOSED";
            var transitions = new ArrayList<String>();
            var codes = new LinkedHashMap<String, Long>();
            Map<String, Double> byBank = new TreeMap<>();
            boolean bankHit = false;

            switch (cause) {
                case GATEWAY_OUTAGE -> {
                    if (target) {
                        attempts = 40 + r.nextInt(120);
                        success = 0.01 + r.nextDouble() * 0.08;
                        error = 0.75 + r.nextDouble() * 0.15;
                        timeout = 0.01 + r.nextDouble() * 0.03;
                        state = switch (variant % 4) {
                            case 0, 1 -> "OPEN";
                            case 2 -> "HALF_OPEN";
                            default -> "CLOSED"; // not enough calls yet to trip
                        };
                        if (!state.equals("CLOSED")) {
                            transitions.add("CLOSED->OPEN at " + NOW.minusSeconds(240 + r.nextInt(400)));
                        }
                        if (state.equals("HALF_OPEN")) {
                            transitions.add("OPEN->HALF_OPEN at " + NOW.minusSeconds(30));
                        }
                    }
                }
                case GATEWAY_DEGRADATION -> {
                    if (target) {
                        success = 0.55 + r.nextDouble() * 0.2;
                        p99 = 900 + r.nextInt(900);
                    }
                }
                case GATEWAY_TIMEOUTS -> {
                    if (target) {
                        timeout = 0.22 + r.nextDouble() * 0.25;
                        success = 0.97 - timeout - 0.03;
                        p99 = 9_400 + r.nextInt(600);
                    }
                }
                case BANK_SPECIFIC_FAILURE -> {
                    if (target) {
                        bankHit = true;
                    }
                }
                case CUSTOMER_DECLINES -> success = 0.80 + r.nextDouble() * 0.06;
                case NO_INCIDENT -> {
                }
            }

            for (String b : BANKS) {
                double s = Math.min(0.995, Math.max(0.0, success + (r.nextDouble() - 0.5) * 0.04));
                if (bankHit && b.equals(bank)) {
                    s = 0.04 + r.nextDouble() * 0.16;
                }
                byBank.put(b, round(s));
            }
            if (bankHit) {
                // Overall rate is the traffic-weighted mix: the failing bank drags it down only partly.
                success = byBank.values().stream().mapToDouble(Double::doubleValue).sum() / BANKS.size();
            }
            double decline = Math.max(0.0, 1.0 - success - timeout - error);

            long failures = Math.round(attempts * (1 - success));
            if (cause == RootCause.GATEWAY_OUTAGE && target) {
                codes.put("gateway_unavailable", Math.round(failures * 0.7));
                codes.put("connection_refused", Math.round(failures * 0.25));
            } else if (cause == RootCause.GATEWAY_DEGRADATION && target) {
                codes.put("processing_error", Math.round(failures * 0.5));
                codes.put("issuer_unavailable", Math.round(failures * 0.3));
                codes.put("insufficient_funds", Math.round(failures * 0.1));
            } else if (cause == RootCause.GATEWAY_TIMEOUTS && target) {
                codes.put("read_timeout", Math.round(failures * 0.85));
                codes.put("insufficient_funds", Math.round(failures * 0.08));
            } else if (bankHit) {
                codes.put("issuer_unavailable", Math.round(failures * 0.7));
                codes.put("insufficient_funds", Math.round(failures * 0.2));
            } else if (cause == RootCause.CUSTOMER_DECLINES) {
                codes.put("insufficient_funds", Math.round(failures * 0.6));
                codes.put("do_not_honor", Math.round(failures * 0.25));
                codes.put("card_expired", Math.round(failures * 0.1));
            } else {
                codes.put("insufficient_funds", Math.round(failures * 0.5));
                codes.put("do_not_honor", Math.round(failures * 0.3));
            }

            metrics.put(g, new AgentViews.GatewayMetrics(g, "15m", attempts, round(success), round(timeout),
                    round(decline), round(error), p99, state, codes, byBank));
            breakers.add(new AgentViews.BreakerStatus(g, state, transitions));
        }

        // Failed payments consistent with the cause, plus background customer declines.
        int rows = 12 + r.nextInt(10);
        for (int i = 0; i < rows; i++) {
            String g = GATEWAYS.get(r.nextInt(3));
            String b = BANKS.get(r.nextInt(4));
            String status = "FAILED";
            String code = r.nextBoolean() ? "insufficient_funds" : "do_not_honor";
            boolean incidentRow = r.nextDouble() < switch (cause) {
                case NO_INCIDENT, CUSTOMER_DECLINES -> 0.0;
                default -> 0.75;
            };
            if (incidentRow) {
                g = gw;
                switch (cause) {
                    case GATEWAY_OUTAGE -> code = "gateway_unavailable";
                    case GATEWAY_DEGRADATION -> code = r.nextBoolean() ? "processing_error" : "issuer_unavailable";
                    case GATEWAY_TIMEOUTS -> {
                        status = "PENDING";
                        code = null;
                    }
                    case BANK_SPECIFIC_FAILURE -> {
                        b = bank;
                        code = "issuer_unavailable";
                    }
                    default -> {
                    }
                }
            }
            failed.add(new AgentViews.FailedPayment(String.format("pay_s%02dx%03d", index, i), status, g, b, code,
                    10_000L + r.nextInt(500_000), NOW.minusSeconds(r.nextInt(900))));
        }
        failed.sort((x, y) -> y.updatedAt().compareTo(x.updatedAt()));

        boolean hasGateway = cause != RootCause.NO_INCIDENT && cause != RootCause.CUSTOMER_DECLINES;
        return new Incident(String.format("inc-%02d-%s-%d", index, cause.name().toLowerCase(), variant),
                QUESTIONS.get((index * 5 + variant) % QUESTIONS.size()), cause, hasGateway ? gw : null,
                cause == RootCause.BANK_SPECIFIC_FAILURE ? bank : null,
                new InMemoryIncidentData(metrics, failed, breakers));
    }

    private static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }
}
