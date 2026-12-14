package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 정부24 공용 작업 지식이 없을 때만 본문과 참고 파일을 함께 넣는다. */
public class V20261206142830__gov24_playbook extends BaseJavaMigration {
    private static final String SITE = "gov24";
    private static final String DIRECTORY = "playbooks/gov24-seed-20261206142830/";
    // 관리자가 등록 도메인으로 먼저 만든 사이트와 보관한 파일도 그대로 둔다.
    private static final String EXISTING = """
        SELECT 1 FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND task_proposal IS NULL
           AND (document_key LIKE 'gov24--file--%' OR document_key LIKE 'gov-kr--file--%')
        """;
    private static final String INSERT = """
        INSERT INTO memory
            (scope, collection, entry_type, document_key, title, content, summary, retrieval,
             always_inject, revision, status, accepted_at, created_at, updated_at)
        VALUES ('SERVICE', 'task-knowledge', 'DOCUMENT', ?, ?, ?, '', 'SEARCH',
                FALSE, 1, 'ACCEPTED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
        """;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        originals().forEach((path, content) -> {
            crc.update(path.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(content.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        });
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        var connection = context.getConnection();
        try (var query = connection.prepareStatement(EXISTING); var rows = query.executeQuery()) {
            if (rows.next()) {
                return;
            }
        }
        Map<String, String> files = originals();
        PlaybookFormat.parse(SITE, files);
        files.forEach(PlaybookFormat::validateContent);
        try (var insert = connection.prepareStatement(INSERT)) {
            for (var file : files.entrySet()) {
                insert.setString(1, PlaybookFormat.documentKey(SITE, file.getKey()));
                insert.setString(2, file.getKey());
                insert.setString(3, file.getValue());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }


    private static Map<String, String> originals() {
        var resolver = new PathMatchingResourcePatternResolver(V20261206142830__gov24_playbook.class.getClassLoader());
        Map<String, String> files = new TreeMap<>();
        try {
            for (var resource : resolver.getResources("classpath*:" + DIRECTORY + "**/*.md")) {
                String url = resource.getURL().toExternalForm();
                String path = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length());
                if (files.putIfAbsent(path, resource.getContentAsString(StandardCharsets.UTF_8)) != null) {
                    throw new IllegalStateException("정부24 작업 지식 원문이 중복됐습니다: " + path);
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("정부24 작업 지식 원문을 읽지 못했습니다", ex);
        }
        return files;
    }
}
