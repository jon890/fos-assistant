package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 기존 담당의 절과 관리자 편집을 남기고, 범용 브라우저로 쇼핑하는 절을 본 파일에 한 번 덧붙인다. */
@Slf4j
public class V20261206142824__shopping_browser_playbook extends BaseJavaMigration {
    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-browser-20261206142824";
    private static final String FILES = """
        SELECT id, document_key, content, revision, retrieval FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key IS NOT NULL AND task_proposal IS NULL
        """;
    private static final String KEEP = """
        INSERT INTO memory_revision
            (memory_id, revision, change_type, scope, owner_user_id, group_id, collection, entry_type, document_key, status,
             title, content, summary, retrieval, data_key_id, changed_by_user_id, reason, changed_at)
        SELECT id, revision, 'UPDATED', scope, owner_user_id, group_id, collection, entry_type, document_key, status,
               title, content, summary, retrieval, data_key_id, NULL, NULL, CURRENT_TIMESTAMP
          FROM memory WHERE id = ? AND revision = ?
        """;
    private static final String APPEND = """
        UPDATE memory SET content = ?, revision = revision + 1, failure_count = 0, updated_at = CURRENT_TIMESTAMP
         WHERE id = ? AND revision = ?
        """;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        sections().forEach((site, body) -> {
            crc.update(site.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(body.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        });
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        for (var entry : sections().entrySet()) {
            append(context.getConnection(), entry.getKey(), entry.getValue());
        }
    }


    private static void append(Connection connection, String site, String body) throws SQLException {
        Map<String, String> files = new HashMap<>();
        Long id = null;
        int revision = 0;
        try (var query = connection.prepareStatement(FILES); var rows = query.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString("document_key");
                if (!site.equals(PlaybookFormat.siteOf(key))) {
                    continue;
                }
                String path = PlaybookFormat.pathOf(key);
                files.put(path, rows.getString("content"));
                if (PlaybookFormat.MAIN.equals(path) && !"ARCHIVE".equals(rows.getString("retrieval"))) {
                    id = rows.getLong("id");
                    revision = rows.getInt("revision");
                }
            }
        }
        if (id == null) {
            return;
        }
        PlaybookFormat.validateContent(site, body);
        try {
            var current = PlaybookFormat.parse(site, files);
            if (current.sections().stream().anyMatch(section -> PlaybookFormat.TERMS.equals(section.key()))) {
                // 새 원문의 마지막 약관 절 대신 관리자가 적은 문구를 유지한다.
                body = body.split("\\n## 약관 \\{#terms}", 2)[0].stripTrailing();
            }
            if (current.sections().stream().anyMatch(section -> section.key().startsWith("browser-"))) {
                log.warn("관리자가 작성한 브라우저 요령을 유지합니다 site={}", site);
                return;
            }
        } catch (IllegalArgumentException ex) {
            log.warn("기존 파일 형식이 맞지 않아 브라우저 요령을 덧붙이지 않았습니다 site={}", site);
            return;
        }
        String content = files.get(PlaybookFormat.MAIN).stripTrailing() + "\n\n" + body;
        files.put(PlaybookFormat.MAIN, content);
        PlaybookFormat.parse(site, files);
        try (var keep = connection.prepareStatement(KEEP); var update = connection.prepareStatement(APPEND)) {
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


    private static Map<String, String> sections() {
        Map<String, String> result = new TreeMap<>();
        var resolver = new PathMatchingResourcePatternResolver(V20261206142824__shopping_browser_playbook.class.getClassLoader());
        try {
            for (var resource : resolver.getResources("classpath*:playbooks/*" + SUFFIX + "/" + PlaybookFormat.MAIN)) {
                String url = resource.getURL().toExternalForm();
                String site = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length(), url.lastIndexOf(SUFFIX));
                if (result.putIfAbsent(site, resource.getContentAsString(StandardCharsets.UTF_8)) != null) {
                    throw new IllegalStateException("같은 사이트의 브라우저 요령이 중복됐습니다");
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("쇼핑 브라우저 요령을 읽지 못했습니다", ex);
        }
        if (result.isEmpty()) {
            throw new IllegalStateException("쇼핑 브라우저 요령이 없습니다");
        }
        return result;
    }
}
