package com.bifos.assistant.user.application;

import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.PurchaseReachRepository;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 맡은 구매가 사이트마다 어디까지 갔는지 사용자 줄에 적는다(docs/features/connectors/purchase-site-reach/design.md 「저장」). 칸은
 * {@code app_user.purchase_reach} 의 {@code {"<등록 도메인>":{"stage":"ORDER_SHEET","at":"..."}}} 이다. 상품, 금액, 주문 번호는 받지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PurchaseReach {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STAGE = "stage";
    private static final String AT = "at";

    private final PurchaseReachRepository reaches;
    private final Clock clock;


    /**
     * 그 사이트의 단계를 올린다. 지금보다 뒤 단계일 때만 단계와 시각을 함께 바꾼다. 부르는 쪽 트랜잭션 안에서 돈다. 칸을 읽지 못하면 경고만 남기고 쓰지 않아,
     * 부르는 쪽의 구매와 결제는 그대로 저장된다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reach(Long userId, String site, PurchaseStage stage) {
        List<String> rows = reaches.lockAndReadJson(userId);
        if (rows.isEmpty()) {
            return;
        }
        try {
            JsonNode read = rows.getFirst() == null ? JSON.createObjectNode() : JSON.readTree(rows.getFirst());
            if (!(read instanceof ObjectNode root)) {
                log.warn("purchase reach is not an object userId={}", userId);
                return;
            }
            JsonNode before = root.get(site);
            if (before != null && PurchaseStage.valueOf(before.path(STAGE).asString("")).compareTo(stage) >= 0) {
                return;
            }
            root.putObject(site).put(STAGE, stage.name()).put(AT, clock.instant().toString());
            reaches.store(userId, JSON.writeValueAsString(root));
        } catch (JacksonException | IllegalArgumentException ex) {
            log.warn("purchase reach unreadable userId={}", userId);
        }
    }


    /** 요청자의 그룹이 사이트마다 가장 멀리 간 단계다. 누가 언제 했는지는 주지 않는다. 읽지 못하는 글은 그 사용자의 기록이 없는 것으로 본다. */
    @Transactional(readOnly = true)
    public Map<String, PurchaseStage> farthest(Long userId) {
        Map<String, PurchaseStage> farthest = new HashMap<>();
        for (String json : reaches.readGroupJson(userId)) {
            stagesOf(json).forEach((site, stage) -> farthest.merge(site, stage, (one, other) -> one.compareTo(other) >= 0 ? one : other));
        }
        return farthest;
    }


    private static Map<String, PurchaseStage> stagesOf(String json) {
        try {
            Map<String, PurchaseStage> stages = new HashMap<>();
            for (var entry : JSON.readTree(json).properties()) {
                stages.put(entry.getKey(), PurchaseStage.valueOf(entry.getValue().path(STAGE).asString("")));
            }
            return stages;
        } catch (JacksonException | IllegalArgumentException ex) {
            log.warn("purchase reach of a group member unreadable");
            return Map.of();
        }
    }
}
