package com.algologs.dto;

import com.algologs.config.AnalysisProperties;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.nio.charset.StandardCharsets;
import org.hibernate.validator.constraintvalidation.HibernateConstraintValidatorContext;

/** Validates {@link MaxCodeSize} against the configured limit. Instantiated by Spring (constructor injection). */
public class MaxCodeSizeValidator implements ConstraintValidator<MaxCodeSize, String> {

    private final int maxBytes;

    public MaxCodeSizeValidator(AnalysisProperties properties) {
        this.maxBytes = properties.code().maxSizeBytes();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        // Cheap upper bound first: a UTF-8 char is at most 3 bytes per UTF-16 unit.
        boolean valid = value.length() * 3L <= maxBytes || value.getBytes(StandardCharsets.UTF_8).length <= maxBytes;
        if (!valid && context instanceof HibernateConstraintValidatorContext hibernate) {
            hibernate.addMessageParameter("max", maxBytes);
        }
        return valid;
    }
}
