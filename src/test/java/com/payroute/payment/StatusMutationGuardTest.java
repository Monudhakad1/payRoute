package com.payroute.payment;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rule 2 as a test: setStatus is declared once (package-private, in Payment) and called from
 * exactly one place, PaymentStateMachine.
 */
class StatusMutationGuardTest {

    @Test
    void setStatusHasExactlyOneCallSite() throws IOException {
        var call = Pattern.compile("\\.setStatus\\(");
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            var callers = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> {
                        try {
                            return call.matcher(Files.readString(p)).find();
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .map(p -> p.getFileName().toString())
                    .toList();
            assertThat(callers).containsExactly("PaymentStateMachine.java");
        }
    }

    @Test
    void setStatusIsNotPublic() throws Exception {
        var method = Payment.class.getDeclaredMethod("setStatus", PaymentStatus.class, java.time.Instant.class);
        assertThat(java.lang.reflect.Modifier.isPublic(method.getModifiers())).isFalse();
        assertThat(java.lang.reflect.Modifier.isProtected(method.getModifiers())).isFalse();
    }
}
