package com.bifos.assistant.quality.store.infra;

import com.bifos.assistant.quality.store.config.EvalDbProperties;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 검사마다 이름이 다른 H2 를 운영과 같은 마이그레이션으로 채운다. 메모리에 두되 연결을 모두 닫아도 JVM 이 끝날 때까지 줄이 남는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvalTestDatabase {

    public static String newUrl() {
        return "jdbc:h2:mem:eval-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    }


    /** 아직 접속하지 않은 평가 DB 다. */
    public static EvalDatabase at(String url) {
        return at(url, Duration.ofMillis(500));
    }


    private static EvalDatabase at(String url, Duration connectionTimeout) {
        return new EvalDatabase(new EvalDbProperties(url, "sa", "", Duration.ofSeconds(10), connectionTimeout));
    }


    /** 접속해 마이그레이션까지 마친 평가 DB 다. */
    public static EvalDatabase connected() {
        // 닿지 못하는 경우를 보는 테스트가 아니므로 느린 기계에서도 기다린다
        EvalDatabase database = at(newUrl(), Duration.ofSeconds(10));
        database.connect(() -> {
        });
        return database;
    }


    /** 서버를 거치지 않고 SQL 을 돌린다. */
    public static void execute(String url, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
            Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
