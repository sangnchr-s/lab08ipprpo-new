package com.autoservice;

import com.autoservice.config.ApplicationConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MonitoringApplicationTest {

    @ParameterizedTest
    @CsvSource({
        "dev, 2, 20",
        "test, 3, 45"
    })
    void runsSmokeDemoWithoutStatusKey(String environment, int workPosts, int slotMinutes) {
        ApplicationConfig config = new ApplicationConfig(environment, workPosts, slotMinutes);

        assertDoesNotThrow(() -> MonitoringApplication.executeDemo(config, null));
    }

    @Test
    void runsSmokeDemoWithStatusKey() {
        ApplicationConfig config = new ApplicationConfig("dev", 2, 20);

        assertDoesNotThrow(() -> MonitoringApplication.executeDemo(config, "test-status-key"));
    }

    @Test
    void providesNonBlankApplicationVersion() {
        assertFalse(MonitoringApplication.applicationVersion().isBlank());
    }
}
