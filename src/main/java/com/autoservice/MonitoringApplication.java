package com.autoservice;

import com.autoservice.model.Car;
import com.autoservice.model.Customer;
import com.autoservice.model.RepairOrder;
import com.autoservice.repository.InMemoryRepairRepository;
import com.autoservice.service.RepairService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Pattern;

public class MonitoringApplication {

    private static final Logger log = LoggerFactory.getLogger(MonitoringApplication.class);
    private static final int PORT = 8086;
    private static final Pattern ORDER_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final String TEXT = "text/plain; charset=utf-8";

    public static void main(String[] args) throws IOException {
        String orderForm;
        try (var page = Objects.requireNonNull(MonitoringApplication.class.getResourceAsStream("/order-form.html"))) {
            orderForm = new String(page.readAllBytes(), StandardCharsets.UTF_8);
        }
        String host = System.getenv().getOrDefault("APP_HOST", "127.0.0.1");
        HttpServer server = HttpServer.create(new InetSocketAddress(host, PORT), 0);
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        RepairService service = new RepairService(new InMemoryRepairRepository(), registry);

        server.createContext("/", exchange -> {
            try (exchange) {
                if (matches(exchange, "/", "GET")) {
                    send(exchange, 200, "text/html; charset=utf-8", orderForm);
                }
            }
        });
        server.createContext("/metrics", exchange -> {
            try (exchange) {
                if (matches(exchange, "/metrics", "GET")) {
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

        server.start();
        log.info("Сервер запущен. GET http://{}:{}/metrics", host, PORT);
    }

    private static void createOrder(HttpExchange exchange, RepairService service) throws IOException {
        String id = new String(exchange.getRequestBody().readNBytes(65), StandardCharsets.UTF_8);
        // Для демонстрации данные клиента и машины фиксированы. Запрос задаёт только номер заказа.
        RepairOrder order = null;
        if (ORDER_ID.matcher(id).matches()) {
            Car car = new Car("c1", "Toyota", "A123BC");
            Customer customer = new Customer("u1", "Иванов", "89001112233");
            order = new RepairOrder(id, car, customer, "Замена масла и фильтра");
        }
        try {
            service.createOrder(order);
        } catch (IllegalArgumentException exception) {
            send(exchange, 400, TEXT, exception.getMessage() + "\n");
            return;
        } catch (IllegalStateException exception) {
            send(exchange, 409, TEXT, exception.getMessage() + "\n");
            return;
        }
        send(exchange, 201, TEXT, "Создан заказ " + id + "\n");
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
