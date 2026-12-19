package org.itmo.backend.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record Payment(
        BigInteger price,
        LocalDate invoice_deadline,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime created_at) {

    public static Payment fromResultSet(ResultSet rs) throws SQLException {
        return new Payment(
                new BigInteger(rs.getString("price")),
                rs.getDate("invoice_deadline").toLocalDate(),
                rs.getObject("created_at", LocalDateTime.class)
        );
    }
}
