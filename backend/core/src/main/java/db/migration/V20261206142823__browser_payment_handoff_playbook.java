package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * 브라우저 공통 요령에 결제 넘기기 절을 더한다. 주문서를 넘기는 때, 넘긴 동안 기다리기, 내역 보고, 결제 뒤 팝업 정리를 적는다
 * (docs/features/connectors/payment-handoff/design.md 의 「확정 단추(REQ5)와 팝업(REQ6)」 과 「내역 대조와 날짜만 보이는 주문」). 앞 배포 그대로인 파일만 새 본문으로 바꾸고 바꾸기 전 본문을 이력에 둔다. 관리자가 편집한
 * 파일은 그대로 두고 경고만 남긴다.
 */
@Slf4j
public class V20261206142823__browser_payment_handoff_playbook extends BaseJavaMigration {
    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-payment-handoff-20261206142823";
    private static final String ORIGINAL_SUFFIX = "-open-first-20261206142814";
    private static final String SELECT = """
        SELECT id, content, revision FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key = ? AND task_proposal IS NULL
        """;
    private static final String KEEP_REVISION = """
        INSERT INTO memory_revision
            (memory_id, revision, change_type, scope, owner_user_id, group_id, collection, entry_type, document_key, status,
             title, content, summary, retrieval, data_key_id, changed_by_user_id, reason, changed_at)
        SELECT id, revision, 'UPDATED', scope, owner_user_id, group_id, collection, entry_type, document_key, status,
               title, content, summary, retrieval, data_key_id, NULL, NULL, CURRENT_TIMESTAMP
          FROM memory WHERE id = ? AND revision = ?
        """;
    private static final String REPLACE = """
        UPDATE memory SET content = ?, revision = revision + 1, failure_count = 0, updated_at = CURRENT_TIMESTAMP
         WHERE id = ? AND revision = ?
        """;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        resources(SUFFIX).forEach((key, content) -> {
            crc.update(key.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(content.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        });
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        apply(context.getConnection(), resources(SUFFIX));
    }


    /**
     * 파일마다 앞 배포 본문({@code <사이트>-open-first-*} 의 본문)과 같을 때만 새 본문으로 바꾼다. 새 본문은 개인 정보 검사를 먼저 지나야 한다.
     *
     * @param replacements 문서 key 에서 새 본문으로의 표
     */
    public static void apply(Connection connection, Map<String, String> replacements) throws SQLException {
        Map<String, String> originals = resources(ORIGINAL_SUFFIX);
        replacements.forEach(PlaybookFormat::validateContent);
        int kept = 0;
        for (var replacement : replacements.entrySet()) {
            String key = replacement.getKey();
            String original = originals.get(key);
            try (var select = connection.prepareStatement(SELECT)) {
                select.setString(1, key);
                try (var rows = select.executeQuery()) {
                    if (!rows.next()) {
                        continue;
                    }
                    if (!rows.getString("content").equals(original)) {
                        kept++;
                        continue;
                    }
                    replace(connection, rows.getLong("id"), rows.getInt("revision"), replacement.getValue());
                }
            }
        }
        if (kept > 0) {
            log.warn("편집돼 그대로 둔 작업 지식 파일 수={}", kept);
        }
    }


    private static void replace(Connection connection, long id, int revision, String content) throws SQLException {
        try (var keep = connection.prepareStatement(KEEP_REVISION); var update = connection.prepareStatement(REPLACE)) {
            keep.setLong(1, id);
            keep.setInt(2, revision);
            update.setString(1, content);
            update.setLong(2, id);
            update.setInt(3, revision);
            if (keep.executeUpdate() != 1 || update.executeUpdate() != 1) {
                throw new SQLException("작업 지식의 버전이 바뀌었습니다");
            }
        }
    }


    private static Map<String, String> resources(String suffix) {
        Map<String, String> result = new TreeMap<>();
        var resolver = new PathMatchingResourcePatternResolver(V20261206142823__browser_payment_handoff_playbook.class.getClassLoader());
        try {
            for (var resource : resolver.getResources("classpath*:playbooks/*" + suffix + "/**/*.md")) {
                String url = resource.getURL().toExternalForm();
                String file = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length());
                int end = file.indexOf(suffix + "/");
                result.put(PlaybookFormat.documentKey(file.substring(0, end), file.substring(end + suffix.length() + 1)),
                    resource.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("브라우저 공통 요령을 읽지 못했습니다", ex);
        }
        if (result.isEmpty()) {
            throw new IllegalStateException("브라우저 공통 요령이 없습니다");
        }
        return result;
    }
}
