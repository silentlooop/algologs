package com.algologs.dto;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Like {@code @Size(max = …)}, but the limit is {@code algologs.code.max-size-bytes} from
 * {@code application.yml} (20 KB) and is measured in UTF-8 bytes. {@code null} is valid (pair with
 * {@code @NotBlank}).
 */
@Documented
@Constraint(validatedBy = MaxCodeSizeValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface MaxCodeSize {

    String message() default "code must be at most {max} bytes";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
