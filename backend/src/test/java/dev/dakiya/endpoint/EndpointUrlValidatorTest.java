package dev.dakiya.endpoint;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EndpointUrlValidatorTest {
    @Test void requiresHttpsByDefault() {
        var validator=new EndpointUrlValidator(false, false);
        assertThrows(IllegalArgumentException.class,()->validator.validate("http://example.com/hook"));
        assertEquals("https",validator.validate("https://8.8.8.8/hook").getScheme());
    }
    @Test void rejectsLocalNamesAndUrlCredentials() {
        var validator=new EndpointUrlValidator(true, false);
        assertThrows(IllegalArgumentException.class,()->validator.validate("http://localhost/hook"));
        assertThrows(IllegalArgumentException.class,()->validator.validate("https://127.0.0.1/hook"));
        assertThrows(IllegalArgumentException.class,()->validator.validate("https://10.1.2.3/hook"));
        assertThrows(IllegalArgumentException.class,()->validator.validate("https://169.254.169.254/hook"));
        assertThrows(IllegalArgumentException.class,()->validator.validate("https://user:pass@example.com/hook"));
    }

    @Test void localReceiverIsAllowedOnlyWhenExplicitlyEnabled() {
        assertThrows(IllegalArgumentException.class,
                () -> new EndpointUrlValidator(true, false).validate("http://127.0.0.1/hook"));
        assertEquals("127.0.0.1", new EndpointUrlValidator(true, true)
                .validate("http://127.0.0.1/hook").getHost());
    }

    @Test void onlyTheConfiguredInboxTokenPathCanUseTheBuiltInPrivateAddressException() {
        var validator = new EndpointUrlValidator(false, false, false, "http://localhost:8080");
        assertEquals("localhost", validator.validate("http://localhost:8080/inbox/abcdefghijklmnopqrstuvwx").getHost());
        assertThrows(IllegalArgumentException.class, () -> validator.validate("http://localhost:8080/admin"));
    }

    @Test void productionModeRequiresHttpsOnTheDefaultPort() {
        var validator = new EndpointUrlValidator(false, false, true, "https://hooks.example.com");
        assertThrows(IllegalArgumentException.class, () -> validator.validate("http://hooks.example.com/inbox/abcdefghijklmnopqrstuvwx"));
        assertThrows(IllegalArgumentException.class, () -> validator.validate("https://hooks.example.com:8443/webhook"));
    }
}
