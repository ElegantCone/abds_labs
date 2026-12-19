package org.itmo.backend.utils;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

public final class ExceptionUtils {
    private ExceptionUtils() {
    }

    public static InvalidRequestException invalid(String name) {
        return new InvalidRequestException("invalid \"" + name + "\" field");
    }

    public static InvalidRequestException invalidParameter(String name) {
        return new InvalidRequestException("invalid \"" + name + "\" parameter");
    }

    public static LocalDate date(Object value, String name) {
        ValidationUtils.validateDate(value, name);
        try {
            return LocalDate.parse(value.toString());
        } catch (DateTimeParseException cause) {
            throw invalid(name);
        }
    }

    public static long unsignedParameter(Map<String, String> parameters, String name, long defaultValue) {
        if (!parameters.containsKey(name)) return defaultValue;
        var value = parameters.get(name);
        ValidationUtils.validateUnsigned(value, name);
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            throw invalidParameter(name);
        }
    }

    public static ResponseEntity<?> badRequest(String message) {
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }

    public static ResponseEntity<?> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Not found"));
    }

    public static ResponseEntity<?> found(Optional<?> value) {
        if (value.isEmpty()) return notFound();
        return ResponseEntity.ok(value.get());
    }

    public static final class InvalidRequestException extends IllegalArgumentException {
        private InvalidRequestException(String message) {
            super(message);
        }
    }
}
