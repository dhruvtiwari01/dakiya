package dev.dakiya;

import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<Map<String, Object>> handle(ResponseStatusException exception) {
        HttpStatusCode status = exception.getStatusCode();
        String detail = exception.getReason() == null ? "Request could not be completed" : exception.getReason();
        return org.springframework.http.ResponseEntity.status(status)
                .body(Map.of("status", status.value(), "detail", detail));
    }
}
