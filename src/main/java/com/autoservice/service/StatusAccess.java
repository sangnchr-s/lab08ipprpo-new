package com.autoservice.service;

import com.autoservice.model.RepairStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class StatusAccess {

    private final byte[] key;

    public StatusAccess(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Обязательная переменная окружения AUTOSERVICE_STATUS_KEY не задана");
        }
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    public void changeStatus(RepairService service, String orderId, RepairStatus status, String suppliedKey) {
        if (suppliedKey == null || !MessageDigest.isEqual(key, suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            throw new SecurityException("Доступ к изменению статуса запрещён");
        }
        service.changeRepairStatus(orderId, status);
    }
}
