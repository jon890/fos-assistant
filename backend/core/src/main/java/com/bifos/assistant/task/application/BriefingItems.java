package com.bifos.assistant.task.application;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.TaskRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 아침 브리핑 줄의 {@code task.briefing_items} 를 풀고 고치고 다시 봉인한다(docs/features/proactive/briefing-personalization/design.md 의 「저장」).
 *
 * <p>이 칸의 유일한 쓰기 길이다. 쓰기는 그 사용자의 브리핑 줄을 잠근 트랜잭션에서 칸을 풀고 고친 뒤 전용 UPDATE 하나로 적는다. 그래서 먼저 읽어 둔 브리핑 엔티티의 저장이 이
 * 칸을 덮지 않는다(rule-68). AAD 는 {@code task:<작업 번호>:briefing_items:user:<작업 주인>} 이다. 암호화가 꺼진 설치는 평문 JSON 을 적는다.
 *
 * <p>JSON 은 {@code {"v": 1, "connectors": {"<플러그인 id>": "<지침>"}}} 이다. 이 클래스가 모르는 칸(웹 서비스 목록 {@code web})은 그대로 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BriefingItems {

    /** 서비스 지침 하나의 상한이다. 앞뒤 빈칸을 뺀 글자 수다(설계 DECISION12). */
    public static final int GUIDE_MAX = 2_000;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CONNECTORS = "connectors";

    private final TaskRepository tasks;
    private final TextCipher cipher;
    private final TransactionTemplate transactions;


    /**
     * 그 브리핑 줄의 서비스 지침이다. 플러그인 id 마다 지침 글이고 칸이 비었으면 빈 표다.
     *
     * @return 풀지 못하면(데이터 key 없음, 깨진 암호문이나 JSON) 빈 값이다. 경고 로그에는 사용자 번호와 까닭 종류만 남긴다
     */
    public Optional<Map<String, String>> connectorGuides(Task task) {
        return read(task).map(BriefingItems::guidesOf);
    }


    /**
     * 요청자의 그 플러그인 지침을 바꾼다. 빈 글이면 그 열쇠를 지운다. 브리핑 줄이 있어야 한다.
     *
     * @throws ApiException 칸을 풀지 못하면 {@code BRIEFING_ITEMS_UNREADABLE}
     */
    public void updateConnectorGuide(Long userId, String connectorId, String instruction) {
        transactions.executeWithoutResult(status -> {
            Task task = tasks.findByOwnerUserIdAndKindForUpdate(userId, TaskKind.BRIEFING)
                .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "this user has no morning briefing"));
            ObjectNode items = read(task)
                .orElseThrow(() -> new ApiException(ErrorCode.BRIEFING_ITEMS_UNREADABLE, "the briefing items could not be opened"));
            items.put("v", 1);
            ObjectNode connectors = items.get(CONNECTORS) instanceof ObjectNode found ? found : items.putObject(CONNECTORS);
            if (instruction.isEmpty()) {
                connectors.remove(connectorId);
            } else {
                connectors.put(connectorId, instruction);
            }
            write(task, JSON.writeValueAsString(items));
        });
    }


    private Optional<ObjectNode> read(Task task) {
        if (task.briefingItems() == null) {
            return Optional.of(JSON.createObjectNode());
        }
        String plain = task.briefingItems();
        if (task.briefingItemsKeyId() != null) {
            Optional<String> opened = cipher.open(task.briefingItemsKeyId(), task.ownerUserId(), aad(task), task.briefingItems());
            if (opened.isEmpty()) {
                log.warn("아침 브리핑 지침 칸을 풀지 못했다 userId={} reason=key", task.ownerUserId());
                return Optional.empty();
            }
            plain = opened.get();
        }
        try {
            if (JSON.readTree(plain) instanceof ObjectNode node) {
                return Optional.of(node);
            }
        } catch (JacksonException ex) {
            // 아래에서 깨진 JSON 으로 알린다
        }
        log.warn("아침 브리핑 지침 칸을 풀지 못했다 userId={} reason=json", task.ownerUserId());
        return Optional.empty();
    }


    private void write(Task task, String plain) {
        Optional<SealedText> sealed = cipher.enabled() ? cipher.seal(task.ownerUserId(), aad(task), plain) : Optional.empty();
        tasks.writeBriefingItems(task.id(), sealed.map(SealedText::content).orElse(plain), sealed.map(SealedText::keyId).orElse(null));
    }


    private static Map<String, String> guidesOf(ObjectNode items) {
        Map<String, String> guides = new LinkedHashMap<>();
        JsonNode connectors = items.get(CONNECTORS);
        if (connectors != null && connectors.isObject()) {
            connectors.properties().forEach(entry -> {
                if (entry.getValue().isString() && !entry.getValue().asString().isBlank()) {
                    guides.put(entry.getKey(), entry.getValue().asString());
                }
            });
        }
        return guides;
    }


    private static String aad(Task task) {
        return "task:" + task.id() + ":briefing_items:user:" + task.ownerUserId();
    }
}
