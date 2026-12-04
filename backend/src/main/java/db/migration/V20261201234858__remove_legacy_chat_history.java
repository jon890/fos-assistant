package db.migration;

import java.sql.Connection;
import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** 옛 대화를 숨기고, 대화 정리 작업이 지우지 않는 옛 기록을 함께 비운다. */
public class V20261201234858__remove_legacy_chat_history extends BaseJavaMigration {

    private static final String TARGETS = """
        SELECT c.id FROM conversation c JOIN app_user u ON u.id = c.user_id
         WHERE c.deleted_at IS NULL AND c.purpose NOT IN ('ROOM', 'CHECK_RUN') AND u.evaluation = FALSE
        """;
    private static final String MAINTENANCE = "'MAINTENANCE_PROPOSED', 'MAINTENANCE_CONFIRMED', 'MAINTENANCE_DENIED'";


    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        forgetFeedback(connection);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM follow_up WHERE status IN ('PROPOSED', 'REJECTED') AND conversation_id IN ("
                + TARGETS + ")");
            statement.executeUpdate("""
                UPDATE proactive_check
                   SET report_json = NULL, report_opened_at = COALESCE(report_opened_at, CURRENT_TIMESTAMP(6))
                 WHERE report_json IS NOT NULL AND conversation_id IN (
                """ + TARGETS + ")");
            statement.executeUpdate("""
                UPDATE conversation SET deleted_at = CURRENT_TIMESTAMP(6)
                 WHERE deleted_at IS NULL AND purpose NOT IN ('ROOM', 'CHECK_RUN')
                   AND user_id IN (SELECT id FROM app_user WHERE evaluation = FALSE)
                """);
        }
    }


    private static void forgetFeedback(Connection connection) throws Exception {
        // 같은 제안의 다른 사건은 그 제안이 어느 기록에서 나왔는지 읽을 수 있을 때 지운다.
        try (Statement read = connection.createStatement();
            var subjects = read.executeQuery("""
                SELECT DISTINCT e.user_id, e.subject_key
                  FROM decision_feedback_event e JOIN conversation c
                    ON c.id = e.conversation_id AND c.user_id = e.user_id
                 WHERE c.id IN (
                """ + TARGETS + ") AND e.event_type NOT IN ('MARKED_IRRELEVANT', 'MARKED_WRONG', " + MAINTENANCE + ")");
            var delete = connection.prepareStatement("""
                DELETE FROM decision_feedback_event
                 WHERE user_id = ? AND subject_key = ? AND event_type NOT IN (
                """ + MAINTENANCE + ")");
            Statement direct = connection.createStatement()) {
            while (subjects.next()) {
                delete.setLong(1, subjects.getLong(1));
                delete.setString(2, subjects.getString(2));
                delete.executeUpdate();
            }
            direct.executeUpdate("""
                DELETE FROM decision_feedback_event
                 WHERE (conversation_id, user_id) IN (
                SELECT c.id, c.user_id FROM conversation c WHERE c.id IN (
                """ + TARGETS + "))");
        }
    }
}
