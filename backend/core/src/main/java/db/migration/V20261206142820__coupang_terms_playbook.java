package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * 약관으로 AI 접속을 금지한 사이트의 공용 playbook 에 {@code terms} 절을 한 번 덧붙인다(docs/features/browser/login-keep/design.md 「약관 안내」).
 * 절은 {@code playbooks/<사이트 key>-terms-20261206142820/PLAYBOOK.md} 리소스가 갖고 사이트 이름을 코드에 두지 않는다. 덧붙이는 규칙(이미 그 절이
 * 있거나 보관한 본 파일이면 건너뜀, 형식이 깨지면 로그만 남김, 덧붙이기 전 본문을 버전 기록에 남김)은
 * {@code V20261206142758__AppendPlaybookSections} 와 같다. 적용된 마이그레이션은 고치지 않으므로 그 로직을 여기 옮겨 둔다.
 */
@Slf4j
public class V20261206142820__coupang_terms_playbook extends BaseJavaMigration {

    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-terms-20261206142820";
    private static final String RESOURCES = "classpath*:playbooks/*" + SUFFIX + "/" + PlaybookFormat.MAIN;
    /** 절의 첫 제목 줄의 표지다. */
    private static final Pattern ANCHOR = Pattern.compile("\\A## [^\\n]*(\\{#[a-z0-9-]+})");
    private static final String FILES = """
        SELECT id, document_key, content, revision, retrieval FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key IS NOT NULL
        """;
    private static final String KEEP_REVISION = """
        INSERT INTO memory_revision
            (memory_id, revision, scope, collection, entry_type, document_key, status, title, content, summary, retrieval,
             change_type, changed_at)
        SELECT id, revision, scope, collection, entry_type, document_key, status, title, content, summary, retrieval,
               'UPDATED', CURRENT_TIMESTAMP
          FROM memory WHERE id = ?
        """;
    private static final String APPEND = """
        UPDATE memory SET content = ?, revision = revision + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND revision = ?
        """;



    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        sections().forEach((site, section) -> {
            crc.update(site.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(section.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        });
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        apply(context.getConnection());
    }


    /** 리소스의 약관 절을 덧붙인다. 엔티티로 스키마를 만든 검사도 같은 길로 채운다. */
    public static void apply(Connection connection) throws SQLException {
        for (var section : sections().entrySet()) {
            append(connection, section.getKey(), section.getValue());
        }
    }


    private static void append(Connection connection, String site, String section) throws SQLException {
        var anchor = ANCHOR.matcher(section);
        if (!anchor.find()) {
            throw new IllegalStateException("덧붙일 절의 첫 줄은 표지가 있는 ## 제목이어야 합니다: " + site);
        }
        String mainKey = PlaybookFormat.documentKey(site, PlaybookFormat.MAIN);
        Map<String, String> files = new HashMap<>();
        Long mainId = null;
        int mainRevision = 0;
        try (PreparedStatement query = connection.prepareStatement(FILES); var rows = query.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString(2);
                String path = PlaybookFormat.pathOf(key);
                if (path == null || !site.equals(PlaybookFormat.siteOf(key))) {
                    continue;
                }
                files.put(path, rows.getString(3));
                if (mainKey.equals(key) && !"ARCHIVE".equals(rows.getString(5))) {
                    mainId = rows.getLong(1);
                    mainRevision = rows.getInt(4);
                }
            }
        }
        if (mainId == null || files.values().stream().anyMatch(content -> content != null && content.contains(anchor.group(1)))) {
            return;
        }
        String appended = files.get(PlaybookFormat.MAIN).stripTrailing() + "\n\n" + section;
        files.put(PlaybookFormat.MAIN, appended);
        try {
            PlaybookFormat.parse(site, files);
            PlaybookFormat.validateContent(site + "/" + PlaybookFormat.MAIN, appended);
        } catch (IllegalArgumentException ex) {
            log.warn("공용 작업 지식에 절을 덧붙이지 않았다. 관리자 화면에서 넣는다 site={} reason={}", site, ex.getMessage());
            return;
        }
        try (PreparedStatement keep = connection.prepareStatement(KEEP_REVISION);
            PreparedStatement update = connection.prepareStatement(APPEND)) {
            keep.setLong(1, mainId);
            keep.executeUpdate();
            update.setString(1, appended);
            update.setLong(2, mainId);
            update.setInt(3, mainRevision);
            update.executeUpdate();
        }
    }


    /** 사이트 key 와 덧붙일 절이다. */
    private static Map<String, String> sections() {
        Map<String, String> sections = new TreeMap<>();
        var resources = new PathMatchingResourcePatternResolver(V20261206142820__coupang_terms_playbook.class.getClassLoader());
        try {
            for (var resource : resources.getResources(RESOURCES)) {
                String url = resource.getURL().toExternalForm();
                String folder = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length()).split("/", 2)[0];
                sections.put(folder.substring(0, folder.length() - SUFFIX.length()), resource.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("약관 절을 읽지 못했습니다", ex);
        }
        if (sections.isEmpty()) {
            throw new IllegalStateException("약관 절이 없습니다");
        }
        return sections;
    }
}
