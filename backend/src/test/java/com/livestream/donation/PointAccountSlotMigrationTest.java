package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;

import com.livestream.TestcontainersConfiguration;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.oracle.OracleContainer;

// V14를 행이 있는 V13 상태의 DB에 적용한다. 앱 스키마는 이미 최신이라, 같은 컨테이너에 따로 사용자(스키마)를
// 만들어 Flyway로 V13까지 올린 뒤 V14 파일의 문장을 Flyway처럼 한 트랜잭션으로 차례로 돌린다(DDL은 그 자리에서
// 커밋된다). 문장 사이에 다른 세션의 쓰기를 끼워 넣으려고 Flyway 대신 직접 돌린다. 끝나면 그 사용자를 지운다.
// 컨텍스트는 다른 통합 테스트와 같은 설정이다(Oracle 컨테이너를 같이 쓴다)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PointAccountSlotMigrationTest {

    private static final String V14 = "db/migration/V14__create_point_account_slot.sql";
    // 테스트 Oracle 컨테이너는 Gradle 실행끼리 같이 쓴다(TestcontainersConfiguration). 동시에 도는 실행끼리 겹치지 않게 프로세스 번호를 붙인다
    private static final String SCHEMA = "V14_RACE_" + ProcessHandle.current().pid();
    private static final String SCHEMA_PASSWORD = "v14race";

    @Autowired
    private OracleContainer oracle;

    private Connection system() throws SQLException {
        return DriverManager.getConnection(oracle.getJdbcUrl(), "system", oracle.getPassword());
    }

    private Connection schema() throws SQLException {
        return DriverManager.getConnection(oracle.getJdbcUrl(), SCHEMA, SCHEMA_PASSWORD);
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(oracle.getJdbcUrl(), SCHEMA, SCHEMA_PASSWORD)
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    // V14 파일의 문장들(주석 줄을 빼고 ;로 나눈다). 첫 문장이 CREATE TABLE이다
    private static List<String> v14Statements() throws IOException {
        try (InputStream in = new ClassPathResource(V14).getInputStream()) {
            String script = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.strip().startsWith("--"))
                    .collect(Collectors.joining("\n"));
            return Arrays.stream(script.split(";")).map(String::strip).filter(sql -> !sql.isEmpty()).toList();
        }
    }

    private void runStatements(List<String> statements) throws SQLException {
        try (Connection connection = schema()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
            }
            connection.commit();
        }
    }

    private static long queryLong(Connection connection, String sql, long param) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, param);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    @BeforeEach
    void createSchema() throws SQLException {
        try (Connection connection = system(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE USER " + SCHEMA + " IDENTIFIED BY " + SCHEMA_PASSWORD
                    + " DEFAULT TABLESPACE users QUOTA UNLIMITED ON users");
            statement.execute("GRANT CREATE SESSION, CREATE TABLE, CREATE SEQUENCE TO " + SCHEMA);
        }
    }

    @AfterEach
    void dropSchema() throws SQLException {
        try (Connection connection = system(); Statement statement = connection.createStatement()) {
            statement.execute("DROP USER " + SCHEMA + " CASCADE");
        }
    }

    @Nested
    @DisplayName("V14__create_point_account_slot.sql")
    class V14 {

        @Test
        @DisplayName("should keep the earn account row plus slot sum equal to its ledger sum when another session commits an earn update while the migration runs (hold that session's uncommitted EARN row UPDATE before the slot INSERT, commit it while the zeroing UPDATE waits)")
        void keepsEarnCommittedDuringMigration() throws Exception {
            flyway("13").migrate();
            List<String> v14 = v14Statements();
            assertThat(v14.get(0)).startsWith("CREATE TABLE point_account_slot");

            // V13 상태: 적립 500이 있는 EARN 계정과 그 원장 한 줄
            long accountId;
            try (Connection connection = schema(); Statement statement = connection.createStatement()) {
                statement.execute("INSERT INTO member (email, password_hash, nickname, role)"
                        + " VALUES ('v14@example.com', 'x', 'v14', 'STREAMER')");
                statement.execute("INSERT INTO point_account (member_id, type, balance)"
                        + " SELECT id, 'EARN', 500 FROM member");
                try (ResultSet rs = statement.executeQuery("SELECT id FROM point_account")) {
                    rs.next();
                    accountId = rs.getLong(1);
                }
                statement.execute("INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)"
                        + " VALUES (" + accountId + ", 1, 'RECEIVE', 500, 500)");
            }

            // V14의 표 만들기는 끝났다(DDL은 그 자리에서 커밋된다)
            runStatements(v14.subList(0, 1));

            // 옛 버전 api의 후원 한 건: EARN 행에 100을 더하고 원장 줄을 쓴 채 아직 커밋하지 않았다
            try (Connection oldApi = schema()) {
                oldApi.setAutoCommit(false);
                try (Statement statement = oldApi.createStatement()) {
                    statement.executeUpdate("UPDATE point_account SET balance = balance + 100 WHERE id = " + accountId);
                    statement.executeUpdate("INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)"
                            + " VALUES (" + accountId + ", 2, 'RECEIVE', 100, 600)");
                }

                CompletableFuture<?> migration = CompletableFuture.runAsync(() -> {
                    try {
                        runStatements(v14.subList(1, v14.size()));
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                });

                // V14 세션이 옛 api 세션의 잠금을 기다리는 지점에 닿은 것을 확인한 뒤에 커밋한다
                boolean waited = false;
                try (Connection connection = system();
                        PreparedStatement statement = connection.prepareStatement(
                                "SELECT COUNT(*) FROM v$session WHERE username = '" + SCHEMA
                                        + "' AND blocking_session IS NOT NULL")) {
                    for (int i = 0; i < 300 && !waited && !migration.isDone(); i++) {
                        try (ResultSet rs = statement.executeQuery()) {
                            rs.next();
                            waited = rs.getLong(1) > 0;
                        }
                        if (!waited) {
                            Thread.sleep(100);
                        }
                    }
                }
                if (!waited && migration.isDone()) {
                    migration.get(); // V14가 기다리지 않고 끝났다면 실패 원인을 그대로 드러낸다
                }
                assertThat(waited).as("V14 waited on the uncommitted earn update").isTrue();

                oldApi.commit();
                migration.get(60, TimeUnit.SECONDS);
            }

            try (Connection connection = schema()) {
                long earned = queryLong(connection,
                        "SELECT a.balance + NVL((SELECT SUM(s.balance) FROM point_account_slot s"
                                + " WHERE s.account_id = a.id), 0) FROM point_account a WHERE a.id = ?",
                        accountId);
                long ledgerSum = queryLong(connection,
                        "SELECT SUM(amount) FROM point_ledger WHERE account_id = ?", accountId);
                assertThat(earned).isEqualTo(ledgerSum);
            }
        }
    }
}
