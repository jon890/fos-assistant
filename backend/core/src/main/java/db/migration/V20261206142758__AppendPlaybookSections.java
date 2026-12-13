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
 * 공용 playbook 본 파일에 절 하나씩을 한 번 덧붙인다. 첫 사용처는 쇼핑 구매 흐름의 단계 보고와 담당의 고르기 절이다
 * (docs/features/connectors/purchase-flow/design.md 의 「작업 지식」).
 *
 * <p>덧붙일 절은 {@code playbooks/<사이트 key>-append-20261206142758/PLAYBOOK.md} 리소스가 갖는다. 사이트 이름을 코드에 두지 않는다(rule-65).
 * 시드 마이그레이션의 입력 파일은 그 체크섬에 들어가 고칠 수 없어, 운영의 공용 파일에 이 마이그레이션이 덧붙인다. 사이트의 어느 파일에든 이미 그 절의 표지가
 * 있거나(관리자가 먼저 넣음) 관리자가 본 파일을 보관했으면 아무것도 하지 않는다. 덧붙인 결과가 작업 지식 파일 형식에 맞지 않으면(관리자가 고친 본문과 겹침)
 * 덧붙이지 않고 로그를 남긴다. 운영 기동을 멈추지 않는다. 덧붙이기 전 본문은 관리자 편집과 같게 {@code memory_revision} 에 버전으로 남긴다.
 */
@Slf4j
public class V20261206142758__AppendPlaybookSections extends BaseJavaMigration {

    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-append-20261206142758";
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
        for (var section : sections().entrySet()) {
            append(context.getConnection(), section.getKey(), section.getValue());
        }
    }


    /** 공용 본 파일 하나에 절 하나를 덧붙인다. 뒤 마이그레이션이 자기 리소스 폴더의 절로 다시 쓴다. */
    static void append(Connection connection, String site, String section) throws SQLException {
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


    /** 이번 마이그레이션의 전용 폴더만 읽는다. 사이트 key 와 덧붙일 절이다. */
    private static Map<String, String> sections() {
        Map<String, String> sections = new TreeMap<>();
        var resources = new PathMatchingResourcePatternResolver(V20261206142758__AppendPlaybookSections.class.getClassLoader());
        try {
            for (var resource : resources.getResources(RESOURCES)) {
                String url = resource.getURL().toExternalForm();
                String folder = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length()).split("/", 2)[0];
                sections.put(folder.substring(0, folder.length() - SUFFIX.length()), resource.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new IllegalStateException("덧붙일 공용 작업 지식 절을 읽지 못했습니다", e);
        }
        return sections;
    }
}
