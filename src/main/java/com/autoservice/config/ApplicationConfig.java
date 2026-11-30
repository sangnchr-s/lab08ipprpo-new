package com.autoservice.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Properties;

public record ApplicationConfig(String environment, int workPosts, int slotMinutes) {

    public static ApplicationConfig load(String propertyPath, String environmentPath) {
        String fileName = propertyPath != null ? propertyPath : environmentPath;
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("Укажите путь к конфигурации через -Dapp.config или APP_CONFIG");
        }

        Properties values = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(fileName))) {
            values.load(reader);
        } catch (InvalidPathException exception) {
            throw new IllegalArgumentException("Некорректный путь к файлу конфигурации");
        } catch (IOException exception) {
            throw new IllegalArgumentException("Не удалось прочитать файл конфигурации: " + fileName);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Некорректный формат конфигурации .properties");
        }

        String environment = required(values, "app.environment");
        if (!environment.equals("dev") && !environment.equals("test")) {
            throw new IllegalArgumentException("Параметр app.environment должен иметь значение dev или test");
        }
        return new ApplicationConfig(environment, positiveInteger(values, "service.work-posts"),
                positiveInteger(values, "service.slot-minutes"));
    }

    private static String required(Properties values, String key) {
        String value = values.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Обязательный параметр не задан: " + key);
        }
        return value.strip();
    }

    private static int positiveInteger(Properties values, String key) {
        String value = required(values, key);
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Параметр " + key + " должен быть целым числом");
        }
        if (number <= 0) {
            throw new IllegalArgumentException("Параметр " + key + " должен быть больше нуля");
        }
        return number;
    }
}
