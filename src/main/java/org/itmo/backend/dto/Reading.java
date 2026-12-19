package org.itmo.backend.dto;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import com.fasterxml.jackson.annotation.JsonProperty;

public record Reading(@JsonProperty("user_id") Long userId,
                      @JsonProperty("gauge_id") Long gaugeId,
                      @JsonProperty("tariff_id") Long tariffId,
                      @JsonProperty("reading_date") LocalDate readingDate,
                      @JsonProperty("day_kw") Long dayKw,
                      @JsonProperty("night_kw") Long nightKw) {

    public static Reading fromResultSet(ResultSet rs) throws SQLException {
        return new Reading(
                rs.getLong("user_id"),
                rs.getLong("gauge_id"),
                rs.getLong("tariff_id"),
                rs.getDate("reading_date").toLocalDate(),
                rs.getLong("day_kw"),
                rs.getLong("night_kw")
        );
    }
}
