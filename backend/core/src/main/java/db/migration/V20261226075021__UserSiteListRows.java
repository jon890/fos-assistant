package db.migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code app_user} 의 {@code site_notices} 와 {@code purchase_reach} JSON 을 한 줄이 사실 하나인 두 표로 옮긴다.
 *
 * <p>읽지 못하는 글은 지금까지 읽던 코드처럼 없는 것으로 보고 넘어간다. 구매 단계는 모르는 단계가 하나라도 있으면 그 사용자의 글 전체를 없는 것으로 본다. 표의
 * 정렬 규칙에서 같은 사이트는 한 줄만 남기고, 구매 단계는 뒤 단계를 남긴다. 옮긴 줄 수와 읽지 못한 글의 수는 INFO 로그 한 줄로 남긴다.
 */
@Slf4j
public class V20261226075021__UserSiteListRows extends BaseJavaMigration {

    private static final int SITE_LENGTH = 253;
    /** 앞에서부터의 순서다. 이 파일이 만들어진 때의 값이라 enum 이 바뀌어도 고치지 않는다. */
    private static final List<String> STAGES = List.of("LOGIN", "ITEM", "ORDER_SHEET", "PAY_CARD", "PAID");
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        int notices = 0;
        int reaches = 0;
        int unreadable = 0;
        for (Texts user : read(connection)) {
            List<Notice> shown = notices(user.siteNotices());
            List<Reach> reached = reaches(user.purchaseReach());
            unreadable += (shown == null ? 1 : 0) + (reached == null ? 1 : 0);
            notices += shown == null ? 0 : insertNotices(connection, user.id(), shown);
            reaches += reached == null ? 0 : insertReaches(connection, user.id(), reached);
        }
        log.info("사용자의 사이트 목록을 표로 옮겼다 notices={} reaches={} unreadable={}", notices, reaches, unreadable);
    }


    private static List<Texts> read(Connection connection) throws SQLException {
        List<Texts> users = new ArrayList<>();
        try (var statement = connection.createStatement();
            var rows = statement.executeQuery("SELECT id, site_notices, purchase_reach FROM app_user"
                + " WHERE site_notices IS NOT NULL OR purchase_reach IS NOT NULL ORDER BY id")) {
            while (rows.next()) {
                users.add(new Texts(rows.getLong(1), rows.getString(2), rows.getString(3)));
            }
        }
        return users;
    }


    /** 읽지 못하는 글이면 null 이다. */
    private static List<Notice> notices(String json) {
        if (json == null) {
            return List.of();
        }
        try {
            JsonNode root = JSON.readTree(json);
            if (!root.isObject()) {
                return null;
            }
            List<Notice> notices = new ArrayList<>();
            for (String kind : List.of("KEEP", "TERMS")) {
                JsonNode sites = root.path(kind.equals("KEEP") ? "keep" : "terms");
                if (sites.isArray()) {
                    sites.forEach(site -> notices.add(new Notice(kind, site.isString() ? site.stringValue() : "")));
                }
            }
            return notices.stream().filter(notice -> storable(notice.site())).toList();
        } catch (JacksonException ex) {
            return null;
        }
    }


    /** 뒤 단계부터 준다. 읽지 못하는 글이면 null 이다. */
    private static List<Reach> reaches(String json) {
        if (json == null) {
            return List.of();
        }
        try {
            JsonNode root = JSON.readTree(json);
            if (!root.isObject()) {
                return null;
            }
            List<Reach> reaches = new ArrayList<>();
            for (var entry : root.properties()) {
                String stage = entry.getValue().path("stage").asString("");
                if (!STAGES.contains(stage)) {
                    return null;
                }
                reaches.add(new Reach(entry.getKey(), stage, time(entry.getValue().path("at").asString(""))));
            }
            return reaches.stream().filter(reach -> storable(reach.site()))
                .sorted(Comparator.comparing((Reach reach) -> STAGES.indexOf(reach.stage())).reversed()).toList();
        } catch (JacksonException ex) {
            return null;
        }
    }


    private static boolean storable(String site) {
        return !site.isBlank() && site.length() <= SITE_LENGTH;
    }


    /** 단계만 있으면 안내를 정할 수 있으므로 시각을 읽지 못해도 줄은 옮긴다. */
    private static LocalDateTime time(String at) {
        try {
            LocalDateTime time = LocalDateTime.ofInstant(Instant.parse(at), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
            return time.getYear() >= 2000 && time.getYear() <= 9999 ? time : null;
        } catch (DateTimeException ex) {
            return null;
        }
    }


    private static int insertNotices(Connection connection, long userId, List<Notice> notices) throws SQLException {
        int inserted = 0;
        try (var insert = connection.prepareStatement("INSERT INTO user_site_notice (user_id, kind, site) SELECT u.id, ?, ? FROM app_user u"
            + " WHERE u.id = ? AND NOT EXISTS (SELECT 1 FROM user_site_notice n WHERE n.user_id = u.id AND n.kind = ? AND n.site = ?)")) {
            for (Notice notice : notices) {
                insert.setString(1, notice.kind());
                insert.setString(2, notice.site());
                insert.setLong(3, userId);
                insert.setString(4, notice.kind());
                insert.setString(5, notice.site());
                inserted += insert.executeUpdate();
            }
        }
        return inserted;
    }


    private static int insertReaches(Connection connection, long userId, List<Reach> reaches) throws SQLException {
        int inserted = 0;
        try (var insert = connection.prepareStatement("INSERT INTO user_purchase_reach (user_id, site, stage, reached_at) SELECT u.id, ?, ?, ? FROM app_user u"
            + " WHERE u.id = ? AND NOT EXISTS (SELECT 1 FROM user_purchase_reach r WHERE r.user_id = u.id AND r.site = ?)")) {
            for (Reach reach : reaches) {
                insert.setString(1, reach.site());
                insert.setString(2, reach.stage());
                insert.setObject(3, reach.at());
                insert.setLong(4, userId);
                insert.setString(5, reach.site());
                inserted += insert.executeUpdate();
            }
        }
        return inserted;
    }


    private record Texts(long id, String siteNotices, String purchaseReach) {
    }

    private record Notice(String kind, String site) {
    }

    private record Reach(String site, String stage, LocalDateTime at) {
    }
}
