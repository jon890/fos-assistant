package com.bifos.assistant.proactive.check.suggest.application;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비서 제안 실행(계기 {@code TASK_SUGGEST})이 남긴 카드를 그 살펴보기 줄의 봉인 칸에 두고, 그 칸과 줄을 다시 읽는다(docs/features/agent/task-catalog/design.md 의
 * 「제안 결과 받기(PR3)」, 「근거를 보이는 제안(PR5, PR6)」 의 저장). 답에서 카드를 고르는 일은 {@link TaskSuggestReceiver} 가 한다.
 *
 * <p>칸은 버전 2({@code {"version":2,"cards":[...],"skipped":[...]}})로 적고 버전 1 과 2 를 모두 읽는다.
 *
 * <p>결과를 적는 끝 처리보다 먼저 적어 {@code FINDINGS} 인데 카드가 없는 순간이 없게 한다. 칸은 비어 있을 때만 한 번 적는다(rule-68). 봉인의 AAD 는
 * {@code proactive_check:<id>:result:user:<user_id>} 다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskSuggestResults {

    static final int VERSION = 2;
    /** 이미 맡긴 일의 갈래와 최근 끝난 일의 줄 상한이다. 넘치면 구역 끝에 「일부 읽지 못함」 을 적는다. */
    public static final int TITLES_MAX = 200;
    /** 같은 부탁이 이만큼 되풀이돼야 예약 카드를 받는다(docs/features/proactive/repeat-schedule/spec.md 의 DECISION1). */
    public static final int REPEAT_MIN = 3;
    /** 닫힌 예약 카드를 찾는 기간이다. 카드는 나온 날에만 숨길 수 있어 쉬는 30일에 하루를 더한다. */
    public static final Duration REPEAT_LOOKBACK = Duration.ofDays(31);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProactiveCheckRepository checks;
    private final TextCipher cipher;
    private final TransactionTemplate transactions;


    /** 남길 카드를 봉인해 그 줄의 칸에 적는다. 봉인할 데이터 key 를 풀지 못하면 {@link IllegalStateException} 이다. */
    void record(ProactiveCheck check, List<SuggestedCard> kept, List<String> skipped) {
        String plain = write(kept, skipped);
        Optional<SealedText> sealed = cipher.seal(check.userId(), aad(check), plain);
        transactions.executeWithoutResult(status -> checks.recordResult(
            check.id(), sealed.map(SealedText::content).orElse(plain), sealed.map(SealedText::keyId).orElse(null)));
    }


    /** 그 줄에 적은 카드다. 없거나 풀지 못하면 비어 있다. 풀지 못한 까닭은 번호만 로그에 남긴다. */
    public List<SuggestedCard> cardsOf(ProactiveCheck check) {
        if (check.resultText() == null) {
            return List.of();
        }
        String plain = check.resultKeyId() == null
            ? check.resultText()
            : cipher.open(check.resultKeyId(), check.userId(), aad(check), check.resultText()).orElse(null);
        if (plain == null) {
            log.warn("비서 제안 카드를 풀지 못했다 checkId={}", check.id());
            return List.of();
        }
        try {
            JsonNode root = JSON.readTree(plain);
            int version = root.path("version").asInt(0);
            if (version != 1 && version != 2) {
                log.warn("비서 제안 카드의 버전을 모른다 checkId={} version={}", check.id(), version);
                return List.of();
            }
            List<SuggestedCard> cards = new ArrayList<>();
            for (JsonNode card : root.path("cards")) {
                cards.add(new SuggestedCard(card.path("id").asString(), card.path("title").asString(), card.path("description").asString(),
                    optional(card, "evidence"), optional(card, "why"), optional(card, "offer"), card.path("goal").asString(),
                    strings(card.path("steps")), card.path("category").asString(), card.path("basis").asString(), strings(card.path("readIds")),
                    optional(card, "readFrom"), longs(card.path("asks"))));
            }
            return cards;
        } catch (JacksonException ex) {
            log.warn("비서 제안 카드를 읽지 못했다 checkId={}", check.id());
            return List.of();
        }
    }


    /** 그 사용자의 그 시각 뒤 비서 제안 줄이다. 번호 순이다. */
    public List<ProactiveCheck> since(Long userId, Instant since) {
        return checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(userId, CheckTrigger.TASK_SUGGEST, since);
    }


    /** 번호로 비서 제안 줄을 찾는다. */
    public Optional<ProactiveCheck> find(Long checkId) {
        return checks.findById(checkId).filter(check -> check.trigger() == CheckTrigger.TASK_SUGGEST);
    }


    /**
     * 그 사용자의 끝난 비서 제안 줄을 지운다. 평가 전용 사용자의 발화가 하루 한 번 제한과 앞 평가가 남긴 지난 제안에 걸리지 않게, 부르는 쪽이 평가 사용자인지 확인하고
     * 쓴다.
     */
    public void forgetEnded(Long userId) {
        transactions.executeWithoutResult(status -> checks.deleteEndedOfUser(userId, CheckTrigger.TASK_SUGGEST, CheckStatus.RUNNING));
    }


    /** 그날 다시 만들지 않는 끝난 줄인가. 카드를 냈거나, 고를 것이 없었거나, 검사가 카드를 모두 버렸다(스펙 DECISION16, DECISION37). */
    public static boolean settled(ProactiveCheck check) {
        return check.status() == CheckStatus.SUCCEEDED && (check.outcome() == CheckOutcome.FINDINGS || check.outcome() == CheckOutcome.NOTHING_NEW
            || check.invalidReason() == CheckInvalidReason.ALL_DROPPED);
    }


    /** 그 사용자가 그 하루에 이미 돌고 있거나 결과를 낸 비서 제안 줄을 가졌는가. 여는 자리의 잠금 안에서 부른다. 실패한 줄은 세지 않아 다시 연다. */
    boolean taken(Long userId, Instant dayStart) {
        return since(userId, dayStart).stream().anyMatch(check -> check.status() == CheckStatus.RUNNING || settled(check));
    }


    private static String write(List<SuggestedCard> cards, List<String> skipped) {
        List<Map<String, Object>> rows = cards.stream().map(card -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", card.id());
            row.put("title", card.title());
            row.put("description", card.description());
            row.put("evidence", card.evidence());
            row.put("why", card.why());
            row.put("offer", card.offer());
            row.put("goal", card.goal());
            row.put("steps", card.steps());
            row.put("category", card.category());
            row.put("basis", card.basis());
            row.put("readIds", card.readIds());
            row.put("readFrom", card.readFrom());
            if (card.repeat()) {
                row.put("asks", card.asks());
            }
            return row;
        }).toList();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        root.put("cards", rows);
        root.put("skipped", skipped);
        return JSON.writeValueAsString(root);
    }


    private static String optional(JsonNode card, String field) {
        JsonNode value = card.get(field);
        return value == null || !value.isString() ? null : value.asString();
    }


    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asString()));
        return values;
    }


    private static List<Long> longs(JsonNode array) {
        List<Long> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asLong()));
        return values;
    }


    private static String aad(ProactiveCheck check) {
        return "proactive_check:" + check.id() + ":result:user:" + check.userId();
    }
}
