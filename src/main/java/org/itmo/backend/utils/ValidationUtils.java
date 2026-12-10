package org.itmo.backend.utils;

import static org.itmo.backend.utils.ExceptionUtils.invalid;
import static org.itmo.backend.utils.ExceptionUtils.invalidParameter;

public class ValidationUtils {

    public static void validateDate(Object value, String fieldName) {
        if (value == null || !value.toString().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw invalid(fieldName);
        }
    }

    public static void validateUnsigned(String value, String fieldName) {
        if (value == null || !value.matches("[0-9]+")) throw invalidParameter(fieldName);
    }
}
