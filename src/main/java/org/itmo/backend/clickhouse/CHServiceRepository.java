package org.itmo.backend.clickhouse;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.itmo.backend.dto.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CHServiceRepository {
    private final JdbcClient jdbcClient;

    public CHServiceRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<User> findUserById(long id) {
        return jdbcClient.sql("SELECT * FROM dim_users_dist FINAL WHERE id = :id LIMIT 1")
                .param("id", id)
                .query((rs, _) -> User.fromResultSet(rs))
                .optional();
    }

    public Optional<Realty> findRealtyById(long id) {
        return jdbcClient.sql("SELECT * FROM dim_realty_dist WHERE id = :id LIMIT 1")
                .param("id", id)
                .query((rs, _) -> Realty.fromResultSet(rs))
                .optional();
    }

    public Optional<Tariff> findTariffByDate(Long id, LocalDate date) {
        return jdbcClient.sql("""
                        SELECT id, name, price_day_kwph, price_night_kwph, valid_from, valid_to
                        FROM dim_tariffs_dist FINAL
                        WHERE (:any_tariff OR id = :id)
                          AND valid_from <= toDateTime(:date) AND toDateTime(:date) < valid_to
                        ORDER BY id ASC
                        LIMIT 1
                        """)
                .param("date", date.toString())
                .param("id", id == null ? 0 : id)
                .param("any_tariff", id == null)
                .query((rs, _) -> Tariff.fromResultSet(rs))
                .optional();
    }

    public List<Reading> findReadingsByRealty(long id, LocalDate dateFrom, LocalDate dateTo) {
        return jdbcClient.sql("""
                        SELECT reading_date, user_id, tariff_id, gauge_id, day_kw, night_kw
                        FROM fact_meter_readings_dist FINAL
                        WHERE realty_id = :id AND reading_date >= :date_from AND reading_date <= :date_to
                        ORDER BY reading_date ASC
                        """)
                .param("id", id)
                .param("date_from", dateFrom)
                .param("date_to", dateTo)
                .query((rs, _) -> Reading.fromResultSet(rs))
                .list();
    }

    public List<Invoice> findInvoicesByRealty(long id, long limit, long offset) {
        return jdbcClient.sql("""
                        SELECT tariff_id, gauge_id, day_kw, night_kw, price, deadline, created_at
                        FROM fact_invoice_dist
                        WHERE realty_id = :id
                        ORDER BY created_at DESC, gauge_id DESC, tariff_id DESC, user_id DESC,
                                 deadline DESC, price DESC, day_kw DESC, night_kw DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("id", id)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, _) -> Invoice.fromResultSet(rs))
                .list();
    }

    public long countInvoicesByRealty(long id) {
        return jdbcClient.sql("SELECT count() FROM fact_invoice_dist WHERE realty_id = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    public List<Payment> findPaymentsByRealty(long id, long limit, long offset) {
        return jdbcClient.sql("""
                        SELECT price, invoice_deadline, created_at
                        FROM fact_payments_dist
                        WHERE realty_id = :id
                        ORDER BY created_at DESC, invoice_deadline DESC, price DESC, user_id DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("id", id)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, _) -> Payment.fromResultSet(rs))
                .list();
    }

    public long countPaymentsByRealty(long id) {
        return jdbcClient.sql("SELECT count() FROM fact_payments_dist WHERE realty_id = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }
}
