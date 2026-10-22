package com.whatif.simulation.persistence.jdbc;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

/**
 * jdbc-it 테스트가 함께 쓰는 일회용 PostgreSQL.
 *
 * <p>접속 정보는 환경변수 WHATIF_IT_DB_URL / WHATIF_IT_DB_USER / WHATIF_IT_DB_PASSWORD, 마이그레이션 위치는
 * Gradle jdbcIntegrationTest가 넘기는 시스템 프로퍼티 whatif.it.migrations(B1 b1/ + B2 b2/ 원본 폴더).
 * 테스트마다 B2 테이블을 비우므로, 처음 연결했을 때 B2 테이블에 행이 있으면 실행하지 않는다(개발 DB 보호).
 */
final class JdbcTestDatabase {

    private static JdbcTestDatabase instance;

    final DataSource dataSource;
    final NamedParameterJdbcTemplate jdbc;
    final TransactionTemplate tx;

    private JdbcTestDatabase() {
        String url = require("WHATIF_IT_DB_URL");
        DriverManagerDataSource ds = new DriverManagerDataSource(url, require("WHATIF_IT_DB_USER"),
                System.getenv().getOrDefault("WHATIF_IT_DB_PASSWORD", ""));
        String locations = System.getProperty("whatif.it.migrations");
        if (locations == null || locations.isBlank()) {
            throw new IllegalStateException("system property whatif.it.migrations is not set (run :simulation:jdbcIntegrationTest)");
        }
        Flyway.configure().dataSource(ds).locations(locations.split(",")).load().migrate();
        this.dataSource = ds;
        this.jdbc = new NamedParameterJdbcTemplate(ds);
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        Long rows = jdbc.getJdbcTemplate().queryForObject(
                "SELECT (SELECT count(*) FROM plan) + (SELECT count(*) FROM simulation) + (SELECT count(*) FROM simulation_result)",
                Long.class);
        if (rows == null || rows != 0) {
            throw new IllegalStateException("B2 tables are not empty; jdbc-it must run on a disposable database: " + url);
        }
    }

    static synchronized JdbcTestDatabase get() {
        if (instance == null) {
            instance = new JdbcTestDatabase();
        }
        return instance;
    }

    void truncateB2Tables() {
        jdbc.getJdbcTemplate().execute("TRUNCATE simulation_result, simulation, plan");
    }

    int count(String table) {
        Integer n = jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }

    private static String require(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is not set");
        }
        return value;
    }
}
