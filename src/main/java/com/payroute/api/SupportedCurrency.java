package com.payroute.api;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Set;

/** Only INR is supported; multi-currency is explicitly out of scope. */
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = SupportedCurrency.Validator.class)
public @interface SupportedCurrency {

    String message() default "unsupported currency; supported: INR";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<SupportedCurrency, String> {
        private static final Set<String> SUPPORTED = Set.of("INR");

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || SUPPORTED.contains(value);
        }
    }
}
