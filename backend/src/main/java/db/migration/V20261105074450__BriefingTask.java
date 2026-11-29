package db.migration;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Statement;
import java.util.Locale;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * 아침 브리핑 일정을 사용자마다 하나로 지키는 생성 열과 유일 색인을 만든다(ADR-20261130 / morning-briefing).
 *
 * <p>생성 열의 문법이 MySQL 과 H2 에서 달라 매일 깨우기의 {@code V77__ProactiveScheduleTask} 처럼 Java 로 나눈다. 줄은 채우지 않는다.
 * 기존 사용자의 브리핑 줄은 Control Plane 이 기동할 때 만든다.
 */
public class V20261105074450__BriefingTask extends BaseJavaMigration {

    private static final String COMMENT = "kind가 BRIEFING일 때 owner_user_id를 복사한 생성 열이며 다른 종류면 NULL이다. 사용자마다 브리핑 줄 하나를 지킨다.";

    private static final String EXPRESSION = "CASE WHEN kind = 'BRIEFING' THEN owner_user_id ELSE NULL END";


    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        boolean mysql = isMysql(connection.getMetaData());
        try (Statement statement = connection.createStatement()) {
            if (mysql) {
                statement.execute("ALTER TABLE task ADD COLUMN briefing_owner_user_id BIGINT GENERATED ALWAYS AS ("
                    + EXPRESSION
                    + ") STORED COMMENT '"
                    + COMMENT
                    + "'");
                statement.execute("ALTER TABLE task ADD UNIQUE KEY uk_task_briefing_owner (briefing_owner_user_id)");
                return;
            }
            statement.execute("ALTER TABLE task ADD COLUMN briefing_owner_user_id BIGINT GENERATED ALWAYS AS (" + EXPRESSION + ")");
            statement.execute("COMMENT ON COLUMN task.briefing_owner_user_id IS '" + COMMENT + "'");
            statement.execute("ALTER TABLE task ADD CONSTRAINT uk_task_briefing_owner UNIQUE (briefing_owner_user_id)");
        }
    }


    private static boolean isMysql(DatabaseMetaData metadata) throws Exception {
        return metadata.getDatabaseProductName().toLowerCase(Locale.ROOT).contains("mysql");
    }
}
