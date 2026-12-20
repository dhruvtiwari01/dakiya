package dev.dakiya.endpoint;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EndpointUrlValidatorTest {
    @Test void requiresHttpsByDefault() {
        var validator=new EndpointUrlValidator(false);
        assertThrows(IllegalArgumentException.class,()->validator.validate("http://example.com/hook"));
        assertEquals("https",validator.validate("https://example.com/hook").getScheme());
    }
    @Test void rejectsLocalNamesAndUrlCredentials() {
        var validator=new EndpointUrlValidator(true);
        assertThrows(IllegalArgumentException.class,()->validator.validate("http://localhost/hook"));
        assertThrows(IllegalArgumentException.class,()->validator.validate("https://127.0.0.1/hook"));
        assertThrows(IllegalArgumentException.class,()->validator.validate("https://user:pass@example.com/hook"));
    }
}
