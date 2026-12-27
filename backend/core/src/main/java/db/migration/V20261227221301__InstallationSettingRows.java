package db.migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * {@code group_setting} 의 줄을 값과 시각 그대로 {@code installation_setting} 으로 옮긴다.
 *
 * <p>같은 종류의 줄이 둘 이상이면 어느 값이 맞는지 여기서 정할 수 없으므로 아무것도 옮기지 않고 멈춘다. 오류에는 설정 종류와 줄 수만 적고 값은 적지 않는다. 사람이 한
 * 줄만 남기고 Flyway 의 실패 기록을 정리(repair)한 뒤 다시 띄운다. MySQL 에서는 실패한 줄이 이력에 남아 다음 기동도 막는다.
 */
@Slf4j
public class V20261227221301__InstallationSettingRows extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        List<String> repeated = repeated(connection);
        if (!repeated.isEmpty()) {
            throw new FlywayException("group_setting has more than one row for the same setting_key, keep one row for each and run again: "
                + String.join(", ", repeated));
        }
        try (var statement = connection.createStatement()) {
            int moved = statement.executeUpdate("INSERT INTO installation_setting (setting_key, setting_value, updated_at)"
                + " SELECT setting_key, setting_value, updated_at FROM group_setting");
            log.info("그룹마다 두던 설정을 설치 전체 설정으로 옮겼다 rows={}", moved);
        }
    }


    /** 줄이 둘 이상인 종류와 그 줄 수다. */
    private static List<String> repeated(Connection connection) throws SQLException {
        List<String> repeated = new ArrayList<>();
        try (var statement = connection.createStatement();
            var rows = statement.executeQuery("SELECT setting_key, COUNT(*) FROM group_setting"
                + " GROUP BY setting_key HAVING COUNT(*) > 1 ORDER BY setting_key")) {
            while (rows.next()) {
                repeated.add(rows.getString(1) + "=" + rows.getLong(2));
            }
        }
        return repeated;
    }
}
