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
        String mode = parseMode(args);
        if (mode == null) {
            System.exit(2);
            return;
        }

        ApplicationConfig config;
        try {
            config = ApplicationConfig.load(System.getProperty("app.config"), System.getenv("APP_CONFIG"));
            log.info("Версия приложения: {}. Окружение: {}, рабочих постов: {}, длительность слота: {} мин.",
                    applicationVersion(), config.environment(), config.workPosts(), config.slotMinutes());
            if (mode.equals("--check-config")) {
                return;
            }
            if (mode.equals("--demo")) {
                executeDemo(config, System.getenv(STATUS_KEY));
                return;
            }
            StatusAccess statusAccess = new StatusAccess(System.getenv(STATUS_KEY));
            startServer(config, statusAccess);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            log.error("Ошибка запуска приложения: {}", exception.getMessage());
            System.exit(2);
        }
    }

    static String applicationVersion() {
        String version = MonitoringApplication.class.getPackage().getImplementationVersion();
        return version != null && !version.isBlank() ? version : "1.0-SNAPSHOT";
    }

    static void executeDemo(ApplicationConfig config, String statusKey) {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try {
            RepairService service = newRepairService(config, registry);
            runDemo(config, service, statusKey, registry);
        } finally {
            registry.close();
        }
    }

    private static String parseMode(String[] args) {
        if (args.length == 0) {
            return "--demo";
        }
        if (args.length == 1 && (args[0].equals("--check-config")
                || args[0].equals("--demo") || args[0].equals("--server"))) {
            return args[0];
        }
        log.error("Ошибка конфигурации: Допустимые параметры запуска: --check-config, --demo и --server");
        return null;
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

    private static void runDemo(ApplicationConfig config, RepairService service,
                                String statusKey, PrometheusMeterRegistry registry) {
        Instant start = Instant.parse("2030-06-01T09:00:00Z");
        for (int post = 1; post <= config.workPosts(); post++) {
            RepairOrder order = service.createOrder(demoOrder("demo-" + post), start);
            var slot = order.getServiceSlot();
            long actualMinutes = ChronoUnit.MINUTES.between(slot.start(), slot.end());
            if (slot.post() != post || actualMinutes != config.slotMinutes()) {
                throw new IllegalStateException("Некорректный слот для записи " + order.getId());
            }
            log.info("{}", describeOrder(order));
        }

        String overflowId = "demo-" + (config.workPosts() + 1);
        try {
            service.createOrder(demoOrder(overflowId), start);
            throw new IllegalStateException("Ожидался отказ при отсутствии свободных постов");
        } catch (IllegalStateException exception) {
            if (!exception.getMessage().contains("Нет свободных рабочих постов")) {
                throw exception;
            }
            log.info("Запись {} отклонена (все {} постов заняты): {}",
                    overflowId, config.workPosts(), exception.getMessage());
        }

        Instant nextStart = start.plus(config.slotMinutes(), ChronoUnit.MINUTES);
        RepairOrder nextOrder = service.createOrder(demoOrder("demo-next"), nextStart);
        if (nextOrder.getServiceSlot().post() != 1) {
            throw new IllegalStateException("После окончания слота должен освободиться первый пост");
        }
        log.info("Запись после окончания слота: {}", describeOrder(nextOrder));

        double total = registry.get("application.operations").counter().count();
        double success = registry.get("application.operations.success").counter().count();
        double errors = registry.get("application.operations.error").counter().count();
        int expectedSuccess = config.workPosts() + 1;
        if (total != expectedSuccess + 1 || success != expectedSuccess || errors != 1.0) {
            throw new IllegalStateException("Несоответствие счётчиков операций после выполнения сценария");
        }

        if (statusKey != null && !statusKey.isBlank()) {
            StatusAccess statusAccess = new StatusAccess(statusKey);
            try {
                statusAccess.changeStatus(service, "demo-1", RepairStatus.DONE, null);
                throw new IllegalStateException("Статус изменён без ключа доступа");
            } catch (SecurityException exception) {
                log.info("{}", exception.getMessage());
            }
            statusAccess.changeStatus(service, "demo-1", RepairStatus.DONE, statusKey);
            log.info("Статус заказа demo-1 после проверки ключа: {}", service.getOrder("demo-1").getRepairStatus());
        }

        log.info("Smoke-проверка пройдена: окружение={}, постов={}, длительность слота={} мин., "
                + "создано={}, отклонено={}",
                config.environment(), config.workPosts(), config.slotMinutes(), expectedSuccess, 1);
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
