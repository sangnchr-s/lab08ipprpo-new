package com.autoservice;

import com.autoservice.config.ApplicationConfig;
import com.autoservice.model.Car;
import com.autoservice.model.Customer;
import com.autoservice.model.RepairOrder;
import com.autoservice.model.RepairStatus;
import com.autoservice.repository.InMemoryRepairRepository;
import com.autoservice.service.RepairService;
import com.autoservice.service.ServiceSchedule;
import com.autoservice.service.StatusAccess;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

public class MonitoringApplication {

    private static final Logger log = LoggerFactory.getLogger(MonitoringApplication.class);
    private static final int PORT = 8086;
    private static final String TEXT = "text/plain; charset=utf-8";
    private static final String STATUS_KEY = "AUTOSERVICE_STATUS_KEY";

    public static void main(String[] args) throws IOException {
        ApplicationConfig config;
        StatusAccess statusAccess;
        try {
            if (args.length > 1 || (args.length == 1
                    && !args[0].equals("--check-config") && !args[0].equals("--demo"))) {
                throw new IllegalArgumentException("Допустимые параметры запуска: --check-config и --demo");
            }
            config = ApplicationConfig.load(System.getProperty("app.config"), System.getenv("APP_CONFIG"));
            log.info("Конфигурация загружена. Окружение {}, рабочих постов {}, длительность слота {} мин.",
                    config.environment(), config.workPosts(), config.slotMinutes());
            if (args.length == 1 && args[0].equals("--check-config")) {
                return;
            }
            statusAccess = new StatusAccess(System.getenv(STATUS_KEY));
        } catch (IllegalArgumentException exception) {
            log.error("Ошибка конфигурации: {}", exception.getMessage());
            System.exit(2);
            return;
        }

        if (args.length == 1) {
            var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
            try {
                runDemo(config, newRepairService(config, registry), statusAccess);
            } finally {
                registry.close();
            }
            return;
        }
        startServer(config, statusAccess);
    }

    private static RepairService newRepairService(ApplicationConfig config, PrometheusMeterRegistry registry) {
        ServiceSchedule schedule = new ServiceSchedule(config.workPosts(), config.slotMinutes());
        return new RepairService(new InMemoryRepairRepository(), registry, schedule);
    }

    private static void startServer(ApplicationConfig config, StatusAccess statusAccess) throws IOException {
        String host = System.getenv().getOrDefault("APP_HOST", "127.0.0.1");
        HttpServer server = HttpServer.create(new InetSocketAddress(host, PORT), 0);
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        RepairService service = newRepairService(config, registry);

        server.createContext("/metrics", exchange -> { // регистриуем маршрут exchange - все что прислал клиент
            try (exchange) {
                if (matches(exchange, "/metrics", "GET")) {
                    // будет обходить весь реестр метрик, собирать актуальные значения со всех счетчиков и давать текст
                    send(exchange, 200, "text/plain; version=0.0.4; charset=utf-8", registry.scrape());
                }
            }
        });
        server.createContext("/orders", exchange -> {
            try (exchange) {
                if (matches(exchange, "/orders", "POST")) {
                    createOrder(exchange, service);
                }
            }
        });
        server.createContext("/orders/status", exchange -> {
            try (exchange) {
                if (matches(exchange, "/orders/status", "PATCH")) {
                    changeStatus(exchange, service, statusAccess);
                }
            }
        });

        server.start();
        log.info("Сервер запущен. GET http://{}:{}/metrics", host, PORT);
    }

    private static void createOrder(HttpExchange exchange, RepairService service) throws IOException {
        String id = readBody(exchange);
        RepairOrder order;
        try {
            String requestedStart = exchange.getRequestHeaders().getFirst("X-Start-At");
            Instant start = requestedStart == null
                    ? Instant.now().truncatedTo(ChronoUnit.MINUTES)
                    : Instant.parse(requestedStart);
            order = service.createOrder(id.isBlank() ? null : demoOrder(id), start);
        } catch (DateTimeParseException exception) {
            send(exchange, 400, TEXT, "X-Start-At должен содержать дату и время ISO 8601\n");
            return;
        } catch (IllegalArgumentException exception) {
            send(exchange, 400, TEXT, exception.getMessage() + "\n");
            return;
        } catch (IllegalStateException exception) {
            send(exchange, 409, TEXT, exception.getMessage() + "\n");
            return;
        }
        send(exchange, 201, TEXT, describeOrder(order) + "\n");
    }

    private static void changeStatus(HttpExchange exchange, RepairService service, StatusAccess statusAccess)
            throws IOException {
        String id = exchange.getRequestHeaders().getFirst("X-Order-Id");
        if (id == null || id.isBlank()) {
            send(exchange, 400, TEXT, "Укажите номер заказа в X-Order-Id\n");
            return;
        }
        RepairStatus status;
        try {
            status = RepairStatus.valueOf(readBody(exchange).strip());
        } catch (IllegalArgumentException exception) {
            send(exchange, 400, TEXT, "Укажите статус NEW, IN_PROGRESS или DONE\n");
            return;
        }
        try {
            statusAccess.changeStatus(service, id, status, exchange.getRequestHeaders().getFirst("X-Status-Key"));
        } catch (SecurityException exception) {
            send(exchange, 403, TEXT, exception.getMessage() + "\n");
            return;
        } catch (IllegalArgumentException exception) {
            send(exchange, 404, TEXT, exception.getMessage() + "\n");
            return;
        } catch (IllegalStateException exception) {
            send(exchange, 409, TEXT, exception.getMessage() + "\n");
            return;
        }
        send(exchange, 200, TEXT, "Статус заказа " + id + " изменён на " + status + "\n");
    }

    private static void runDemo(ApplicationConfig config, RepairService service, StatusAccess statusAccess) {
        Instant start = Instant.parse("2030-06-01T09:00:00Z");
        for (int attempt = 1; attempt <= 4; attempt++) {
            RepairOrder order;
            try {
                order = service.createOrder(demoOrder("demo-" + attempt), start);
            } catch (IllegalStateException exception) {
                if (attempt <= config.workPosts()) {
                    throw exception;
                }
                log.info("Запись demo-{} отклонена. {}", attempt, exception.getMessage());
                break;
            }
            if (attempt > config.workPosts()) {
                throw new IllegalStateException("Число записей превысило количество рабочих постов");
            }
            log.info("{}", describeOrder(order));
        }

        try {
            statusAccess.changeStatus(service, "demo-1", RepairStatus.DONE, null);
            throw new IllegalStateException("Статус изменён без ключа доступа");
        } catch (SecurityException exception) {
            log.info("{}", exception.getMessage());
        }
        statusAccess.changeStatus(service, "demo-1", RepairStatus.DONE, System.getenv(STATUS_KEY));
        log.info("Статус заказа demo-1 после проверки ключа: {}", service.getOrder("demo-1").getRepairStatus());
    }

    private static RepairOrder demoOrder(String id) {
        Car car = new Car("c1", "Toyota", "A123BC");
        Customer customer = new Customer("u1", "Иванов", "89001112233");
        return new RepairOrder(id, car, customer, "Замена масла и фильтра");
    }

    private static String describeOrder(RepairOrder order) {
        var slot = order.getServiceSlot();
        return "Создан заказ %s, пост %d, слот %s — %s"
                .formatted(order.getId(), slot.post(), slot.start(), slot.end());
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static boolean matches(HttpExchange exchange, String path, String method) throws IOException {
        if (!path.equals(exchange.getRequestURI().getPath())) {
            send(exchange, 404, TEXT, "Ресурс не найден\n");
            return false;
        }
        if (!method.equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", method);
            send(exchange, 405, TEXT, "Метод не поддерживается\n");
            return false;
        }
        return true;
    }

    private static void send(HttpExchange exchange, int status, String contentType, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
