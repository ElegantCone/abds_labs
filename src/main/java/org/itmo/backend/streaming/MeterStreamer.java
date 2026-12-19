package org.itmo.backend.streaming;

import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

@Component
public class MeterStreamer {
    private final JdbcClient jdbc;
    private final String broker;
    private final CountDownLatch finished = new CountDownLatch(1);
    private final AtomicReference<Exception> sendFailure = new AtomicReference<>();
    private volatile boolean running;

    public MeterStreamer(JdbcClient jdbc, @Value("${KAFKA_HOST:localhost}:${KAFKA_PORT:9092}") String broker) {
        this.jdbc = jdbc;
        this.broker = broker;
    }

    public void publish() {
        var properties = Map.<String, Object>ofEntries(
                Map.entry("bootstrap.servers", broker),
                Map.entry("key.serializer", StringSerializer.class),
                Map.entry("value.serializer", StringSerializer.class),
                Map.entry("acks", "all"),
                Map.entry("enable.idempotence", true),
                Map.entry("compression.type", "lz4"),
                Map.entry("batch.size", 65_536),
                Map.entry("linger.ms", 20),
                Map.entry("max.block.ms", 10_000),
                Map.entry("request.timeout.ms", 10_000),
                Map.entry("delivery.timeout.ms", 20_000)
        );
        running = true;
        try {
            var invoices = loadInvoices();
            var meters = new HashMap<Long, Meter>();
            try (var producer = new KafkaProducer<String, String>(properties)) {
                for (var entry : invoices.entrySet()) {
                    if (!running) break;
                    YearMonth month = entry.getKey();
                    for (int day = 1; day <= month.lengthOfMonth() && running; day++) {
                        for (var invoice : entry.getValue()) {
                            var meter = meters.get(invoice.realtyId());
                            if (meter == null || meter.gauge != invoice.gaugeId()) {
                                meter = new Meter(invoice.gaugeId());
                                meters.put(invoice.realtyId(), meter);
                            }
                            meter.day += portion(invoice.day(), day, month.lengthOfMonth());
                            meter.night += portion(invoice.night(), day, month.lengthOfMonth());
                            var date = month.atDay(day);
                            send(producer, "gauges", invoice.realtyId(), """
                                    {"realty_id":%d,"user_id":%d,"tariff_id":%d,"gauge_id":%d,"reading_date":"%s","day_kw":%d,"night_kw":%d,"created_at":"%s 20:00:00"}
                                    """.formatted(invoice.realtyId(), invoice.userId(), invoice.tariffId(), invoice.gaugeId(),
                                    date, meter.day, meter.night, date));
                            if (day == month.lengthOfMonth()) {
                                sendPayments(producer, invoice, month);
                            }
                        }
                    }
                    producer.flush();
                    if (sendFailure.get() != null) {
                        throw new IllegalStateException("Kafka rejected a stream batch", sendFailure.get());
                    }
                }
            }
        } finally {
            running = false;
            finished.countDown();
        }
    }

    private Map<YearMonth, List<Billing>> loadInvoices() {
        var realties = new HashSet<>(jdbc.sql("SELECT id FROM dim_realty_dist").query(Long.class).list());
        var gauges = new HashSet<>(jdbc.sql("SELECT id FROM dim_gauges_dist").query(Long.class).list());
        var rows = jdbc.sql("""
                SELECT realty_id, user_id, tariff_id, gauge_id, day_kw, night_kw, price, deadline
                FROM fact_invoice_dist
                ORDER BY deadline, realty_id
                """).query((rs, _) -> new Billing(
                rs.getLong("realty_id"), rs.getLong("user_id"), rs.getLong("tariff_id"), rs.getLong("gauge_id"),
                rs.getLong("day_kw"), rs.getLong("night_kw"), rs.getLong("price"),
                rs.getDate("deadline").toLocalDate()
        )).list();
        if (rows.isEmpty()) throw new IllegalStateException("Load the datasets with make setup before streaming");
        for (var row : rows) {
            if (!realties.contains(row.realtyId()) || !gauges.contains(row.gaugeId())) {
                throw new IllegalStateException("Invoice refers to an unknown realty or gauge: " + row);
            }
        }
        return rows.stream().collect(Collectors.groupingBy(
                row -> YearMonth.from(row.deadline()).minusMonths(1),
                LinkedHashMap::new, Collectors.toList()));
    }

    private static long portion(long total, int day, int daysInMonth) {
        return total * day / daysInMonth - total * (day - 1) / daysInMonth;
    }

    private void sendPayments(KafkaProducer<String, String> producer, Billing invoice, YearMonth month) {
        long pattern = (invoice.realtyId() + month.getMonthValue()) % 20;
        if (pattern < 2 || invoice.price() == 0) return;
        if (pattern < 5 && invoice.price() > 1) {
            long first = invoice.price() / 2;
            sendPayment(producer, invoice, first, 5);
            sendPayment(producer, invoice, invoice.price() - first, 2);
        } else {
            sendPayment(producer, invoice, invoice.price(), 3);
        }
    }

    private void sendPayment(KafkaProducer<String, String> producer, Billing invoice, long price, int daysBefore) {
        send(producer, "payments", invoice.realtyId(), """
                {"realty_id":%d,"user_id":%d,"price":%d,"invoice_deadline":"%s","created_at":"%s 12:00:00"}
                """.formatted(invoice.realtyId(), invoice.userId(), price, invoice.deadline(),
                invoice.deadline().minusDays(daysBefore)));
    }

    private void send(KafkaProducer<String, String> producer, String stream, long realtyId, String json) {
        long shard = (realtyId - 1) % 3 + 1;
        producer.send(new ProducerRecord<>(stream + "_shard" + shard, Long.toString(realtyId), json.strip()),
                (_, failure) -> {
                    if (failure != null) sendFailure.compareAndSet(null, failure);
                });
    }

    @PreDestroy
    void stop() throws InterruptedException {
        if (running) {
            running = false;
            finished.await(25, TimeUnit.SECONDS);
        }
    }

    private record Billing(long realtyId, long userId, long tariffId, long gaugeId, long day, long night,
                           long price, LocalDate deadline) {
    }

    private static final class Meter {
        private final long gauge;
        private long day;
        private long night;

        private Meter(long gauge) {
            this.gauge = gauge;
        }
    }
}
