package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.io.UncheckedIOException;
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

/** 쇼핑 사이트의 화면 흐름 파일에 범용 브라우저로 상품을 찾고 주문서를 넘기는 요령을 더한다. */
@Slf4j
public class V20261206142831__shopping_browser_playbooks extends BaseJavaMigration {
    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-shopping-20261206142831";
    private static final String FLOW = "references/flow.md";
    private static final String FILES = """
        SELECT document_key, content FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND task_proposal IS NULL
           AND document_key IS NOT NULL AND retrieval <> 'ARCHIVE'
        """;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        flows().forEach((site, content) -> {
            crc.update(site.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(content.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        });
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        Map<String, String> replacements = new TreeMap<>();
        for (var entry : flows().entrySet()) {
            String site = entry.getKey();
            String key = PlaybookFormat.documentKey(site, FLOW);
            PlaybookFormat.validateContent(key, entry.getValue());
            if (compatible(connection, site, entry.getValue())) {
                replacements.put(key, entry.getValue());
            }
        }
        // 두 사이트의 화면 흐름은 같은 정리본에서 출발한다. 그 원문과의 대조, 이력 저장과 버전 검사를 그대로 쓴다.
        V20261206142813__coupang_login_playbook.apply(connection, replacements);
    }


    /** 다른 파일에 관리자가 같은 절을 추가했다면 사이트 전체를 읽을 수 없게 되므로 교체하지 않는다. */
    private static boolean compatible(Connection connection, String site, String content) throws SQLException {
        Map<String, String> files = new HashMap<>();
        try (var query = connection.prepareStatement(FILES); var rows = query.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString(1);
                if (site.equals(PlaybookFormat.siteOf(key))) {
                    files.put(PlaybookFormat.pathOf(key), rows.getString(2));
                }
            }
        }
        try {
            var current = PlaybookFormat.parse(site, files);
            if (current.sections().stream().anyMatch(section -> section.key().startsWith("browser-"))) {
                log.warn("관리자가 작성한 브라우저 요령을 유지합니다. site={}", site);
                return false;
            }
            files.put(FLOW, content);
            PlaybookFormat.parse(site, files);
            return true;
        } catch (IllegalArgumentException ex) {
            log.warn("기존 작업 지식과 합칠 수 없어 화면 흐름을 그대로 둡니다. site={}", site);
            return false;
        }
    }


    private static Map<String, String> flows() {
        Map<String, String> result = new TreeMap<>();
        var resolver = new PathMatchingResourcePatternResolver(V20261206142831__shopping_browser_playbooks.class.getClassLoader());
        try {
            for (var resource : resolver.getResources("classpath*:playbooks/*" + SUFFIX + "/" + FLOW)) {
                String url = resource.getURL().toExternalForm();
                String site = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length(), url.lastIndexOf(SUFFIX));
                if (result.putIfAbsent(site, resource.getContentAsString(StandardCharsets.UTF_8)) != null) {
                    throw new IllegalStateException("쇼핑 화면 흐름 파일이 중복됐습니다. " + site);
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        if (result.isEmpty()) {
            throw new IllegalStateException("쇼핑 화면 흐름 파일이 없습니다.");
        }
        return result;
    }
}
