package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 근거로 삼을 사용자의 글이 없는 옛 예약을 닫고 확인을 기다리게 하는 마이그레이션을 본다. 값은 합성이다. */
class ScheduledInstructionConfirmMigrationTest {

    private static final long VERSION = 20261227153558L;

    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;


    String[] createDatabase() {
        return new String[] {"jdbc:h2:mem:scheduled-confirm-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", ""};
    }


    @Test
    @DisplayName("정한 때만 있고 근거가 없는 보통 예약만 닫아 확인을 기다리게 하고, 근거가 있거나 이미 닫힌 예약과 지켜보기, 브리핑은 그대로 둔다")
    void closesOnlyTurnsWithoutBasis() {
        String[] database = createDatabase();
        source = new DriverManagerDataSource(database[0], database[1], database[2]);
        jdbc = new JdbcTemplate(source);
        // 물음표는 그 버전의 파일이 없어도 그 앞까지 적용한다는 뜻이다
        migrateTo((VERSION - 1) + "?");
        jdbc.update("insert into app_user (id, email, display_name, group_id, role, created_at) values (101, 'confirm-101@example.com', '검사', 1, 'MEMBER', CURRENT_TIMESTAMP)");
        String decided = "2026-12-26 01:02:03.456789";
        task(1, "TURN", decided, false, null);
        task(2, "TURN", decided, false, "[7]");
        task(3, "TURN", decided, true, "[7]");
        task(4, "TURN", null, false, null);
        task(5, "TURN", null, true, null);
        task(6, "WATCH", decided, false, null);
        task(7, "BRIEFING", decided, false, null);

        migrateTo("latest");

        assertThat(rows()).containsExactly("1:닫힘:확인 대기:근거 없음", "2:열림:확인함:[7]", "3:열림:확인 대기:[7]", "4:닫힘:확인함:근거 없음",
            "5:닫힘:확인 대기:근거 없음", "6:열림:확인함:근거 없음", "7:열림:확인함:근거 없음");
        assertThat(jdbc.queryForObject("select count(*) from task where cast(user_instructed_at as char(26)) = ?", Integer.class, decided))
            .as("남긴 때는 바꾸지 않는다").isEqualTo(4);
    }


    private void task(long id, String kind, String instructedAt, boolean unconfirmed, String requests) {
        jdbc.update("insert into task (id, public_id, owner_user_id, agent_id, title, instruction, state, conversation_mode, notify, created_at, updated_at, kind,"
            + " trigger_type, cron_expr, missed_policy, user_instructed_at, instruction_unconfirmed, request_message_ids)"
            + " values (?, ?, 101, 1, '메일 정리', '광고 메일을 보관해 줘', 'ACTIVE', 'NEW_PER_RUN', 'ALWAYS', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?,"
            + " 'CRON', '0 9 * * *', 'SKIP', ?, ?, ?)", id, new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte)id}, kind, instructedAt, unconfirmed, requests);
    }


    private List<String> rows() {
        return jdbc.queryForList("select concat(id, ':', case when user_instructed_at is null then '닫힘' else '열림' end, ':',"
            + " case when instruction_unconfirmed then '확인 대기' else '확인함' end, ':', coalesce(request_message_ids, '근거 없음')) from task order by id", String.class);
    }


    private void migrateTo(String target) {
        Flyway.configure().dataSource(source).locations("classpath:db/migration").outOfOrder(true).target(target).load().migrate();
    }
}
