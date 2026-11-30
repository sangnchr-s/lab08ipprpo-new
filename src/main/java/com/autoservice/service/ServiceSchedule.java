package com.autoservice.service;

import com.autoservice.model.RepairOrder;
import com.autoservice.model.ServiceSlot;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public record ServiceSchedule(int workPosts, int slotMinutes) {

    public ServiceSlot findFreeSlot(Instant start, List<RepairOrder> orders) {
        Instant end;
        try {
            end = start.plus(slotMinutes, ChronoUnit.MINUTES);
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException("Время окончания слота выходит за допустимый диапазон");
        }

        Set<Integer> busyPosts = new HashSet<>();
        for (RepairOrder order : orders) {
            ServiceSlot slot = order.getServiceSlot();
            if (slot != null && slot.overlaps(start, end)) {
                busyPosts.add(slot.post());
            }
        }

        int post = 1;
        while (post <= busyPosts.size() && busyPosts.contains(post)) {
            post++;
        }
        if (post > workPosts) {
            throw new IllegalStateException("Нет свободных рабочих постов на выбранное время");
        }
        return new ServiceSlot(post, start, end);
    }
}
