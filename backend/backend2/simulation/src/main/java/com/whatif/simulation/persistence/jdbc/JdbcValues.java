package com.whatif.simulation.persistence.jdbc;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * JDBC 값 변환. 모든 Repository가 같은 규칙을 쓴다.
 *
 * <ul>
 *   <li>timestamptz ↔ Instant: UTC OffsetDateTime으로 주고받는다(세션 TimeZone과 무관). 마이크로초로 절삭한다.</li>
 *   <li>date ↔ LocalDate.</li>
 *   <li>enum ↔ name() 문자열. DB에 정의 외 값이 있으면 IllegalStateException.</li>
 *   <li>jsonb ↔ String: SQL에서 CAST(:p AS jsonb)로 넣고 텍스트로 읽는다.</li>
 * </ul>
 */
final class JdbcValues {

    private JdbcValues() {
    }

    /** PostgreSQL timestamptz 정밀도(마이크로초). 반올림 대신 절삭해 Java 쪽 결과를 결정적으로 만든다. */
    static Instant toDbPrecision(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }

    static MapSqlParameterSource addInstant(MapSqlParameterSource params, String name, Instant value) {
        OffsetDateTime odt = value == null ? null : OffsetDateTime.ofInstant(toDbPrecision(value), ZoneOffset.UTC);
        return params.addValue(name, odt, Types.TIMESTAMP_WITH_TIMEZONE);
    }

    static MapSqlParameterSource addDate(MapSqlParameterSource params, String name, LocalDate value) {
        return params.addValue(name, value, Types.DATE);
    }

    static MapSqlParameterSource addEnum(MapSqlParameterSource params, String name, Enum<?> value) {
        return params.addValue(name, value == null ? null : value.name(), Types.VARCHAR);
    }

    /** jsonb 파라미터. SQL 쪽은 CAST(:name AS jsonb). */
    static MapSqlParameterSource addJson(MapSqlParameterSource params, String name, String json) {
        return params.addValue(name, json, Types.VARCHAR);
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static LocalDate date(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    static <E extends Enum<E>> E enumValue(ResultSet rs, String column, Class<E> type) throws SQLException {
        String value = rs.getString(column);
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("unknown " + type.getSimpleName() + " in column " + column + ": " + value, e);
        }
    }
}
