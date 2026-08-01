package com.jyong.ai.structured.validation.constraint;

import javax.validation.ConstraintValidator;
import javax.validation.ConstraintValidatorContext;

/** `null` 由 @NotNull 等约束处理，本校验器只负责非空字符串的 code point 长度。 */
public class CodePointSizeValidator implements ConstraintValidator<CodePointSize, CharSequence> {
    private int min;
    private int max;

    @Override
    public void initialize(CodePointSize constraint) {
        min = constraint.min();
        max = constraint.max();
    }

    @Override
    public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
        if (value == null) return true;
        String text = value.toString();
        int length = text.codePointCount(0, text.length());
        return length >= min && length <= max;
    }
}
