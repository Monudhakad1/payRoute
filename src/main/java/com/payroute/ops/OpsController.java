package com.payroute.ops;

import com.payroute.payment.PaymentNotFoundException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Read-only operations API. Only GET mappings exist under /ops, so any mutating verb is a 405
 * by construction.
 */
@RestController
@RequestMapping("/ops")
class OpsController {

    private static final Duration MAX_WINDOW = Duration.ofHours(24);

    private final OpsQueries queries;

    OpsController(OpsQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/gateways")
    OpsViews.GatewaysResponse gateways(@RequestParam(defaultValue = "60m") String window) {
        return queries.gateways(parseWindow(window));
    }

    @GetMapping("/gateways/traffic")
    OpsViews.TrafficResponse traffic(@RequestParam(defaultValue = "60m") String window) {
        return queries.traffic(parseWindow(window));
    }

    @GetMapping("/payments")
    OpsViews.Page<OpsViews.PaymentRow> payments(@RequestParam(required = false) String status,
                                                @RequestParam(required = false) String bank,
                                                @RequestParam(required = false) String gateway,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "25") int size) {
        return queries.payments(status, bank, gateway, page, size);
    }

    @GetMapping("/payments/{publicId}")
    OpsViews.PaymentDetail payment(@PathVariable String publicId) {
        return queries.payment(publicId).orElseThrow(() -> new PaymentNotFoundException(publicId));
    }

    @GetMapping("/summary")
    OpsViews.Summary summary() {
        return queries.summary();
    }

    /** "60m", "2h", "30s", "1d" → Duration, capped at 24h. */
    static Duration parseWindow(String window) {
        if (window == null || !window.matches("\\d{1,5}[smhd]")) {
            throw new IllegalArgumentException("window must look like 60m, 2h or 1d");
        }
        long n = Long.parseLong(window.substring(0, window.length() - 1));
        var d = switch (window.charAt(window.length() - 1)) {
            case 's' -> Duration.ofSeconds(n);
            case 'm' -> Duration.ofMinutes(n);
            case 'h' -> Duration.ofHours(n);
            default -> Duration.ofDays(n);
        };
        return d.compareTo(MAX_WINDOW) > 0 ? MAX_WINDOW : d;
    }
}
