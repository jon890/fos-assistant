package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import lombok.extern.slf4j.Slf4j;

/**
 * 네이버 쇼핑 공용 playbook 본 파일에 구매 단계 보고와 담당의 고르기 절을 한 번 덧붙인다(docs/features/connectors/purchase-flow/design.md 의 「작업
 * 지식」).
 *
 * <p>시드 마이그레이션의 입력 파일은 그 체크섬에 들어가 고칠 수 없어, 운영의 공용 파일에 이 마이그레이션이 덧붙인다. 사이트의 어느 파일에든 이미 그 절이
 * 있거나(관리자가 먼저 넣음) 관리자가 본 파일을 보관했으면 아무것도 하지 않는다. 덧붙인 결과가 작업 지식 파일 형식에 맞지 않으면(관리자가 고친 본문과 겹침) 덧붙이지 않고 로그를 남긴다.
 * 운영 기동을 멈추지 않는다. 덧붙이기 전 본문은 관리자 편집과 같게 {@code memory_revision} 에 버전으로 남긴다.
 */
@Slf4j
public class V20261206142752__AppendNaverShoppingStepGuide extends BaseJavaMigration {

    static final String SITE = "naver-shopping";
    static final String ANCHOR = "{#purchase-steps}";
    static final String SECTION = """
        ## 구매 단계 보고 {#purchase-steps}

        맡긴 일로 고르기와 주문을 진행하면 맡긴 일 카드가 단계 줄로 보인다. 단계 이름과 순서는 이 절이 정한다. 대화에서 바로 진행할 때는 이 보고를 하지 않는다.

        1. 일을 시작하면 `agent_report` 를 `steps: true` 로 한 번 부른다. 칸은 아래 여섯 단계이고 모두 `not_yet` 이다. 칸의 `stage` 에 괄호 안의 종류를 넣는다
           - 상품 찾기와 판매처 비교(`find`)
           - 옵션과 수량, 판매처 고르기(`pick`)
           - 주문서 준비(`checkout`)
           - 배송지와 결제 수단 확인(`review`)
           - 최종 결제 승인(`approve`)
           - 결제와 주문 확인(`result`)
        2. 단계가 끝날 때마다 그 칸을 `applied` 와 한 줄 결과로 바꿔 다시 부른다. 고르기 단계의 결과에는 고른 판매처와 고른 까닭을 쓴다
        3. 사용자가 고르기를 맡겼으면 비교 뒤 `prepare_offer` 에 `pick`(`reason: delegated`)을 넣는다. 비교나 찾기만 맡았으면 바로 살 후보가 여럿일 때 `pick` 없이 카드를 띄우고, 하나면 `pick`(`reason: single`)을 넣는다. 사용자가 직접 고르겠다고 했으면 후보 수와 상관없이 `pick` 을 넣지 않는다
        4. 고르기 카드를 띄운 뒤에는 기다리며 실행을 끝낸다. 사람이 고른 결과는 다음 실행의 입력으로 온다. 담당이 골랐다는 답이 오면 그 카드 번호로 `approval_resume` 을 부른다
        """;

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
    public void migrate(Context context) throws SQLException {
        append(context.getConnection());
    }


    /** 테스트에서도 같은 규칙을 쓴다. 호출자가 트랜잭션을 마친다. */
    static void append(Connection connection) throws SQLException {
        String mainKey = PlaybookFormat.documentKey(SITE, PlaybookFormat.MAIN);
        Map<String, String> files = new HashMap<>();
        Long mainId = null;
        int mainRevision = 0;
        try (PreparedStatement query = connection.prepareStatement(FILES); var rows = query.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString(2);
                String path = PlaybookFormat.pathOf(key);
                if (path == null || !SITE.equals(PlaybookFormat.siteOf(key))) {
                    continue;
                }
                files.put(path, rows.getString(3));
                if (mainKey.equals(key) && !"ARCHIVE".equals(rows.getString(5))) {
                    mainId = rows.getLong(1);
                    mainRevision = rows.getInt(4);
                }
            }
        }
        if (mainId == null || files.values().stream().anyMatch(content -> content != null && content.contains(ANCHOR))) {
            return;
        }
        String appended = files.get(PlaybookFormat.MAIN).stripTrailing() + "\n\n" + SECTION;
        files.put(PlaybookFormat.MAIN, appended);
        try {
            PlaybookFormat.parse(SITE, files);
            PlaybookFormat.validateContent(SITE + "/" + PlaybookFormat.MAIN, appended);
        } catch (IllegalArgumentException ex) {
            log.warn("네이버 쇼핑 공용 작업 지식에 구매 단계 절을 덧붙이지 않았다. 관리자 화면에서 넣는다 reason={}", ex.getMessage());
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
}
