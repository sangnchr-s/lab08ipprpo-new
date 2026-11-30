package com.autoservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationConfigTest {

    private static final String DEV_VALUES = """
            app.environment=dev
            service.work-posts=2
            service.slot-minutes=20
            """;

    @TempDir
    private Path tempDirectory;

    @Test
    void loadsDevAndTestAndPrefersSystemProperty() throws IOException {
        Path devFile = Files.writeString(tempDirectory.resolve("dev.properties"), DEV_VALUES);
        Path testFile = Files.writeString(tempDirectory.resolve("test.properties"), """
                app.environment=test
                service.work-posts=3
                service.slot-minutes=45
                """);
        ApplicationConfig dev = ApplicationConfig.load(devFile.toString(), testFile.toString());
        ApplicationConfig test = ApplicationConfig.load(null, testFile.toString());

        assertEquals(new ApplicationConfig("dev", 2, 20), dev);
        assertEquals(new ApplicationConfig("test", 3, 45), test);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "app.environment=prod | app.environment | dev или test",
        "service.work-posts=abc | service.work-posts | целым числом",
        "service.work-posts=0 | service.work-posts | больше нуля",
        "service.slot-minutes=-5 | service.slot-minutes | больше нуля",
        "service.slot-minutes= | service.slot-minutes | не задан",
        "'' | service.slot-minutes | не задан"
    })
    void rejectsInvalidValues(String replacement, String key, String expectedMessage) throws IOException {
        Path path = tempDirectory.resolve("invalid.properties");
        Files.writeString(path, DEV_VALUES.replaceAll("(?m)^" + Pattern.quote(key) + "=.*$", replacement));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> ApplicationConfig.load(path.toString(), null));
        assertTrue(exception.getMessage().contains(key));
        assertTrue(exception.getMessage().contains(expectedMessage));
    }

    @Test
    void rejectsMissingPath() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> ApplicationConfig.load(null, null));
        assertTrue(exception.getMessage().contains("Укажите путь"));
    }

    @Test
    void refusesToFallBackAfterAnExplicitInvalidPath() {
        Path missingPath = tempDirectory.resolve("missing.properties");
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> ApplicationConfig.load(missingPath.toString(), "config/dev.properties"));
        assertTrue(exception.getMessage().contains("Не удалось прочитать"));
        assertTrue(exception.getMessage().contains("missing.properties"));
    }
}
