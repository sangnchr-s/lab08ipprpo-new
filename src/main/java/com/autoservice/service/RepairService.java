package com.autoservice.service;

import com.autoservice.model.RepairOrder;
import com.autoservice.model.RepairStatus;
import com.autoservice.repository.RepairRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;

public class RepairService {

    private static final Logger log = LoggerFactory.getLogger(RepairService.class);

    private final RepairRepository repairRepository;
    private final ServiceSchedule schedule;
    private final Counter operations;
    private final Counter successfulOperations;
    private final Counter failedOperations;
    private final Counter successfulOrders;
    private final Counter failedOrders;

    public RepairService(RepairRepository repairRepository) {
        this(repairRepository, new SimpleMeterRegistry());
    }

    // MeterRegistry registry - реестр куда все классы программы записывают свою метрики
    public RepairService(RepairRepository repairRepository, MeterRegistry registry) {
        this(repairRepository, registry, null);
    }

    public RepairService(RepairRepository repairRepository, MeterRegistry registry, ServiceSchedule schedule) {
        this.repairRepository = repairRepository;
        this.schedule = schedule;
        // В библиотеке Micrometer создание счётчика разделено на два этапа:
        // сначала ты собираешь черновик с настройками, а затем превращаешь его в рабочий счётчик.
        // создаем черновик с настройкаим и в него по цепочке слаживаю парметры счетчика
        operations = Counter.builder("application.operations")
                // описание: что именно он будет считать
                .description("Все попытки создать заказ, включая ошибки.")
                // берет все настройки из черновика, создает объект типа Counter и записывает в переменную operations
                .register(registry);
        successfulOperations = Counter.builder("application.operations.success")
                .description("Попытки, после которых заказ сохранился.")
                .register(registry);
        failedOperations = Counter.builder("application.operations.error")
                .description("Попытки создания заказа, завершившиеся ошибкой.")
                .register(registry);
        // тут мы добавляем два счетчика с одним и тем же именем, но с разными тегами
        var ordersByResult = Counter.builder("autoservice.orders")
                .description("Попытки создать заказ автосервиса по результату: success или error.")
                .withRegistry(registry);
        successfulOrders = ordersByResult.withTag("result", "success");
        failedOrders = ordersByResult.withTag("result", "error");
    }

    public RepairOrder createOrder(RepairOrder order) {
        return createOrder(order, Instant.now());
    }

    public synchronized RepairOrder createOrder(RepairOrder order, Instant start) {
        try {
            RepairOrder createdOrder = saveNewOrder(order, start);
            successfulOperations.increment();
            successfulOrders.increment();
            return createdOrder;
        } catch (RuntimeException exception) {
            failedOperations.increment();
            failedOrders.increment();
            throw exception;
        } finally {
            operations.increment();
        }
    }

    private RepairOrder saveNewOrder(RepairOrder order, Instant start) {
        if (order == null || order.getCar() == null) {
            log.error("Ошибка создания заказа: не указан заказ или автомобиль");
            throw new IllegalArgumentException("Заказ и автомобиль должны быть указаны");
        }
        log.info("Начато создание заказа {} для автомобиля {}", order.getId(), order.getCar());

        if (repairRepository.findById(order.getId()) != null) {
            log.warn("Заказ {} уже существует, повторное создание отклонено", order.getId());
            throw new IllegalStateException("Заказ уже существует: " + order.getId());
        }

        if (schedule != null) {
            order.assignServiceSlot(schedule.findFreeSlot(start, repairRepository.findAll()));
        }
        repairRepository.save(order);
        log.info("Заказ {} успешно создан", order.getId());
        return order;
    }

    public synchronized void acceptCar(String orderId) {
        RepairOrder order = requireOrder(orderId);
        if (order.isCompleted()) {
            throw new IllegalStateException("Нельзя принять автомобиль: заказ уже завершён");
        }
        if (order.getRepairStatus() != RepairStatus.NEW) {
            throw new IllegalStateException("Нельзя принять автомобиль: заказ уже в работе");
        }
        order.setRepairStatus(RepairStatus.IN_PROGRESS);
        repairRepository.save(order);
    }

    public synchronized void changeRepairStatus(String orderId, RepairStatus newStatus) {
        RepairOrder order = requireOrder(orderId);
        if (order.isCompleted()) {
            throw new IllegalStateException("Нельзя менять статус: заказ уже завершён");
        }
        order.setRepairStatus(newStatus);
        repairRepository.save(order);
    }


    public synchronized void completeOrder(String orderId) {
        RepairOrder order = requireOrder(orderId);
        if (order.isCompleted()) {
            throw new IllegalStateException("Заказ уже завершён");
        }
        if (order.getRepairStatus() != RepairStatus.DONE) {
            throw new IllegalStateException("Нельзя завершить заказ: ремонт ещё не выполнен");
        }
        order.markCompleted();
        repairRepository.save(order);
    }

    public synchronized void issueCar(String orderId) {
        RepairOrder order = requireOrder(orderId);
        if (!order.isCompleted()) {
            throw new IllegalStateException("Нельзя выдать автомобиль: заказ ещё не завершён");
        }
        order.markIssued();
        repairRepository.save(order);
    }

    public synchronized RepairOrder getOrder(String orderId) {
        return requireOrder(orderId);
    }

    private RepairOrder requireOrder(String orderId) {
        RepairOrder order = repairRepository.findById(orderId);
        if (order == null) {
            throw new IllegalArgumentException("Заказ не найден: " + orderId);
        }
        return order;
    }
}
