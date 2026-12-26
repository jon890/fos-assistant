package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.testsupport.LogCapture;
import db.migration.V20261226075021__UserSiteListRows;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** app_user 의 사이트 안내와 구매 단계 JSON 칸을 두 표로 옮기고 칸을 지우는 마이그레이션을 본다. 값은 합성이다. */
class UserSiteListsMigrationTest {

    private static final long FIRST_VERSION = 20261226075020L;

    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;


    String[] createDatabase() {
        return new String[] {"jdbc:h2:mem:site-lists-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", ""};
    }


    @BeforeEach
    void setUp() {
        String[] database = createDatabase();
        source = new DriverManagerDataSource(database[0], database[1], database[2]);
        jdbc = new JdbcTemplate(source);
        // 물음표는 그 버전의 파일이 없어도 그 앞까지 적용한다는 뜻이다
        migrateTo((FIRST_VERSION - 1) + "?");
    }


    @Test
    @DisplayName("여러 사용자의 안내와 구매 단계를 사용자마다 줄로 옮기고, 빈 칸인 사용자는 줄이 없으며, 옮긴 줄 수를 로그 한 줄로 남기고 옛 칸을 지운다")
    void movesEveryUser() {
        user(101, "{\"keep\":[\"coupang.com\",\"naver.com\"],\"terms\":[\"coupang.com\"]}",
            "{\"example.com\":{\"stage\":\"PAID\",\"at\":\"2026-12-01T01:02:03.456789Z\"},\"example.org\":{\"stage\":\"LOGIN\",\"at\":\"2026-12-02T00:00:00Z\"}}");
        user(102, "{\"terms\":[\"coupang.com\"]}", null);
        user(103, null, "{\"example.com\":{\"stage\":\"ITEM\",\"at\":\"2026-12-03T00:00:00Z\"}}");
        user(104, null, null);
        user(105, "{}", "{}");

        assertThat(migrate()).isEqualTo("사용자의 사이트 목록을 표로 옮겼다 notices=4 reaches=3 unreadable=0");

        assertThat(notices()).containsExactly("101:KEEP:coupang.com", "101:KEEP:naver.com", "101:TERMS:coupang.com", "102:TERMS:coupang.com");
        assertThat(reaches()).containsExactly("101:example.com:PAID", "101:example.org:LOGIN", "103:example.com:ITEM");
        assertThat(jdbc.queryForObject("select cast(reached_at as char(26)) from user_purchase_reach where user_id = 101 and site = 'example.com'", String.class))
            .as("UTC 그대로").isEqualTo("2026-12-01 01:02:03.456789");
        assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where lower(table_name) = 'app_user'"
            + " and lower(column_name) in ('site_notices', 'purchase_reach')" + inThisDatabase(), Integer.class)).isZero();
    }


    @Test
    @DisplayName("깨진 글과 모르는 단계는 그 칸만 없는 것으로 보고 나머지를 옮기며 마이그레이션이 끝난다")
    void skipsUnreadableValues() {
        user(101, "{", "{\"example.com\":{\"stage\":\"ITEM\",\"at\":\"2026-12-03T00:00:00Z\"}}");
        user(102, "[]", "{");
        user(103, "", "[]");
        user(104, "{\"keep\":\"coupang.com\",\"terms\":[1,\"\",null,{},\"naver.com\"]}", "{\"example.com\":{\"stage\":\"PAID\"},\"example.org\":{\"stage\":\"LATER\"}}");
        user(105, "{\"keep\":[\"" + "a".repeat(254) + "\",\"kakao.com\"]}", "{\"example.net\":{\"stage\":\"PAY_CARD\",\"at\":\"어제\"}}");

        assertThat(migrate()).isEqualTo("사용자의 사이트 목록을 표로 옮겼다 notices=2 reaches=2 unreadable=6");

        assertThat(notices()).containsExactly("104:TERMS:naver.com", "105:KEEP:kakao.com");
        assertThat(reaches()).containsExactly("101:example.com:ITEM", "105:example.net:PAY_CARD");
        assertThat(jdbc.queryForObject("select count(*) from user_purchase_reach where reached_at is null", Integer.class)).as("시각을 읽지 못한 줄").isEqualTo(1);
    }


    @Test
    @DisplayName("한 칸 안에 같은 사이트가 겹쳐 있으면 한 줄만 옮긴다")
    void movesDuplicatesOnce() {
        user(101, "{\"keep\":[\"coupang.com\",\"coupang.com\",\"naver.com\"]}", null);

        assertThat(migrate()).isEqualTo("사용자의 사이트 목록을 표로 옮겼다 notices=2 reaches=0 unreadable=0");

        assertThat(notices()).containsExactly("101:KEEP:coupang.com", "101:KEEP:naver.com");
    }


    @Test
    @DisplayName("사용자를 지우면 옮긴 줄도 함께 지워지고 다른 사용자의 줄은 남는다")
    void deletesRowsWithUser() {
        user(101, "{\"keep\":[\"coupang.com\"]}", "{\"example.com\":{\"stage\":\"ITEM\",\"at\":\"2026-12-03T00:00:00Z\"}}");
        user(102, "{\"keep\":[\"coupang.com\"]}", "{\"example.com\":{\"stage\":\"PAID\",\"at\":\"2026-12-03T00:00:00Z\"}}");
        migrate();

        jdbc.update("delete from app_user where id = 101");

        assertThat(notices()).containsExactly("102:KEEP:coupang.com");
        assertThat(reaches()).containsExactly("102:example.com:PAID");
    }


    /** 남은 마이그레이션을 끝까지 적용하고 옮긴 줄 수를 적은 로그를 준다. */
    String migrate() {
        try (LogCapture logs = LogCapture.of(V20261226075021__UserSiteListRows.class)) {
            migrateTo("latest");
            assertThat(logs.messages(Level.INFO)).hasSize(1);
            return logs.messages(Level.INFO).getFirst();
        }
    }


    void user(long id, String siteNotices, String purchaseReach) {
        jdbc.update("insert into app_user (id, email, display_name, group_id, role, created_at, site_notices, purchase_reach)"
            + " values (?, ?, '검사', 1, 'MEMBER', CURRENT_TIMESTAMP, ?, ?)", id, "site-lists-" + id + "@example.com", siteNotices, purchaseReach);
    }


    List<String> notices() {
        return jdbc.queryForList("select concat(user_id, ':', kind, ':', site) from user_site_notice order by user_id, kind, site", String.class);
    }


    List<String> reaches() {
        return jdbc.queryForList("select concat(user_id, ':', site, ':', stage) from user_purchase_reach order by user_id, site", String.class);
    }


    /** MySQL 의 information_schema 는 서버의 모든 데이터베이스를 보이므로 이 검사의 것만 고른다. */
    String inThisDatabase() {
        return "";
    }


    private void migrateTo(String target) {
        Flyway.configure().dataSource(source).locations("classpath:db/migration").outOfOrder(true).target(target).load().migrate();
    }
}
