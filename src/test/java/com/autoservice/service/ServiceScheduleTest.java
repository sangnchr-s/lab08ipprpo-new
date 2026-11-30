package com.autoservice.service;

import com.autoservice.model.Car;
import com.autoservice.model.Customer;
import com.autoservice.model.RepairOrder;
import com.autoservice.model.RepairStatus;
import com.autoservice.model.ServiceSlot;
import com.autoservice.repository.InMemoryRepairRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceScheduleTest {

    private static final Instant START = Instant.parse("2030-06-01T09:00:00Z");

    @ParameterizedTest
    @CsvSource({"2,20", "3,45"})
    void appliesCapacityAndDuration(int workPosts, int slotMinutes) {
        RepairService service = newService(workPosts, slotMinutes);
        Instant end = START.plus(slotMinutes, ChronoUnit.MINUTES);
        for (int post = 1; post <= workPosts; post++) {
            var order = service.createOrder(newOrder("order-" + post), START);
            assertEquals(new ServiceSlot(post, START, end), order.getServiceSlot());
        }

        IllegalStateException full = assertThrows(IllegalStateException.class,
                () -> service.createOrder(newOrder("next"), end.minusSeconds(1)));
        assertTrue(full.getMessage().contains("Нет свободных рабочих постов"));
        assertThrows(IllegalArgumentException.class, () -> service.getOrder("next"));

        var next = service.createOrder(newOrder("next"), end);
        assertEquals(1, next.getServiceSlot().post());
        assertEquals(end, next.getServiceSlot().start());
    }

    @Test
    void requiresCorrectKeyToChangeStatus() {
        RepairService service = newService(2, 20);
        service.createOrder(newOrder("order"), START);
        String key = UUID.randomUUID().toString();
        StatusAccess access = new StatusAccess(key);

        assertThrows(SecurityException.class, () -> access.changeStatus(service, "order", RepairStatus.DONE, null));
        assertThrows(SecurityException.class,
                () -> access.changeStatus(service, "order", RepairStatus.DONE, key + "x"));
        assertEquals(RepairStatus.NEW, service.getOrder("order").getRepairStatus());

        access.changeStatus(service, "order", RepairStatus.DONE, key);
        assertEquals(RepairStatus.DONE, service.getOrder("order").getRepairStatus());
    }

    private RepairService newService(int workPosts, int slotMinutes) {
        ServiceSchedule schedule = new ServiceSchedule(workPosts, slotMinutes);
        return new RepairService(new InMemoryRepairRepository(), new SimpleMeterRegistry(), schedule);
    }

    private RepairOrder newOrder(String id) {
        Car car = new Car("c1", "Toyota", "A123BC");
        Customer customer = new Customer("u1", "Иванов", "89001112233");
        return new RepairOrder(id, car, customer, "Замена масла");
    }
}
