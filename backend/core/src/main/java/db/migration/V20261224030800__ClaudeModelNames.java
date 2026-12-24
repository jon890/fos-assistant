package db.migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Claude 구독 범주에 저장된 별칭과 5.5 이름을, 지금까지 읽을 때마다 바꿔 주던 이름으로 한 번 고쳐 쓴다.
 *
 * <p>읽을 때 바꾸는 코드는 이 파일과 함께 없앴다. 남겨 두면 관리자가 추가한 {@code claude-opus-5-5} 도 5.6 으로 바뀐다. 다른 범주와
 * 공용 단계는 건드리지 않고, 읽지 못하는 줄은 그대로 둔다. 표의 이름은 이 파일이 만들어진 때의 값이라 새 모델이 나와도 고치지 않는다.
 */
public class V20261224030800__ClaudeModelNames extends BaseJavaMigration {

    private static final String CATEGORY = "claude-subscription";
    private static final Map<String, String> NAMES = Map.of(
        "opus", "claude-opus-5-6",
        "claude-opus-5-5", "claude-opus-5-6",
        "sonnet", "claude-sonnet-5-6",
        "claude-sonnet-5-5", "claude-sonnet-5-6",
        "haiku", "claude-haiku-5-5");
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        Map<Long, String> changed = new LinkedHashMap<>();
        try (var statement = connection.createStatement();
            var rows = statement.executeQuery("SELECT group_id, setting_value FROM group_setting WHERE setting_key = 'MODEL'")) {
            while (rows.next()) {
                String next = renamed(rows.getString(2));
                if (next != null) {
                    changed.put(rows.getLong(1), next);
                }
            }
        }
        try (var update = connection.prepareStatement(
            "UPDATE group_setting SET setting_value = ? WHERE group_id = ? AND setting_key = 'MODEL'")) {
            for (Map.Entry<Long, String> row : changed.entrySet()) {
                update.setString(1, row.getValue());
                update.setLong(2, row.getKey());
                update.executeUpdate();
            }
        }
    }


    /** 바꿀 이름이 없거나 읽지 못하면 null 이다. */
    private static String renamed(String value) {
        JsonNode root;
        try {
            root = JSON.readTree(value);
        } catch (JacksonException ex) {
            return null;
        }
        boolean changed = false;
        for (JsonNode tier : root.path("personal").path(CATEGORY).path("tiers")) {
            JsonNode model = tier.path("model");
            String next = model.isString() ? NAMES.get(model.asText()) : null;
            if (next != null && tier instanceof ObjectNode node) {
                node.put("model", next);
                changed = true;
            }
        }
        return changed ? JSON.writeValueAsString(root) : null;
    }
}
