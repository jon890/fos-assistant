package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.WatchResult;
import com.bifos.assistant.proactive.check.domain.WatchResultBlock;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 조건 지켜보기(계기 {@code WATCH})의 결과를 받아 그 살펴보기 줄의 봉인 칸에 두고 다시 읽는다. 입력 글도 여기서 만든다
 * (docs/features/proactive/condition-watch/design.md 의 「확인 실행」).
 *
 * <p>칸은 비어 있을 때만 한 번 적는다(rule-68). 로그에는 줄 번호와 까닭 분류만 남기고 본 글은 넣지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WatchResults {

    static final String OPENING = "지켜보는 일을 한 번 확인한다. Control Plane 지시대로 지금 상태를 보고 새 소식인지 정한다.";
    static final String UNREADABLE = "지난 상태를 읽지 못함";
    private static final int VERSION = 1;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProactiveCheckRepository checks;
    private final TextCipher cipher;
    private final TransactionTemplate transactions;


    /** 마지막 답의 결과 블록을 읽어 봉인해 적는다. 읽지 못하면 {@code INVALID_RESULT} 이고 아무것도 적지 않는다. */
    SuggestReceipt receive(ProactiveCheck check, String output) {
        WatchResultBlock.Read read = WatchResultBlock.read(output);
        if (read.invalid() != null) {
            log.warn("지켜보기 결과 블록을 읽지 못했다 checkId={} reason={}", check.id(), read.invalid());
            return new SuggestReceipt(CheckOutcome.INVALID_RESULT, read.invalid());
        }
        WatchResult result = read.result();
        String plain = write(result);
        Optional<SealedText> sealed = cipher.seal(check.userId(), aad(check), plain);
        transactions.executeWithoutResult(status -> checks.recordResult(
            check.id(), sealed.map(SealedText::content).orElse(plain), sealed.map(SealedText::keyId).orElse(null)));
        return new SuggestReceipt(result.news() || result.halted() ? CheckOutcome.FINDINGS : CheckOutcome.NOTHING_NEW, null);
    }


    /** 그 줄에 적은 결과다. 지켜보기 줄이 아니거나, 적지 않았거나, 풀지 못하면 비어 있다. */
    public Optional<WatchResult> resultOf(ProactiveCheck check) {
        if (check.trigger() != CheckTrigger.WATCH || check.resultText() == null) {
            return Optional.empty();
        }
        String plain = check.resultKeyId() == null
            ? check.resultText()
            : cipher.open(check.resultKeyId(), check.userId(), aad(check), check.resultText()).orElse(null);
        if (plain == null) {
            log.warn("지켜보기 결과를 풀지 못했다 checkId={}", check.id());
            return Optional.empty();
        }
        try {
            JsonNode root = JSON.readTree(plain);
            if (root.path("version").asInt(0) != VERSION) {
                log.warn("지켜보기 결과의 버전을 모른다 checkId={}", check.id());
                return Optional.empty();
            }
            return Optional.of(new WatchResult(root.path("state").asString(), root.path("notify").asBoolean(false), optional(root, "notice"),
                optional(root, "source"), optional(root, "halt")));
        } catch (JacksonException ex) {
            log.warn("지켜보기 결과를 읽지 못했다 checkId={}", check.id());
            return Optional.empty();
        }
    }


    /** 확인 한 번의 입력이다. 이름과 지시문은 사용자의 부탁이고, 지난 결과는 바깥 화면에서 온 글이라 감싼다(rule-55). */
    static String input(WatchContext context, Instant now, ZoneId zone, String zoneName) {
        StringBuilder input = new StringBuilder(OPENING)
            .append("\n\n지금 시각: ").append(BriefingInput.now(now.atZone(zone), zoneName))
            .append("\n\n지켜보는 일: ").append(context.title())
            .append("\n\n사용자의 부탁\n").append(context.instruction());
        past(input, "마지막 확인", context.last(), "처음 확인한다", zone, zoneName);
        past(input, "마지막으로 알린 것", context.notified(), "아직 알린 적이 없다", zone, zoneName);
        input.append("\n\n사이트가 막아 멈춘 다른 지켜보기\n").append(context.blocked().isEmpty() ? "없음"
            : ExternalData.wrap(context.blocked().stream()
                .map(other -> "- " + other.title() + ": " + (other.state() == null ? UNREADABLE : other.state()))
                .collect(Collectors.joining("\n"))));
        return input.toString();
    }


    private static void past(StringBuilder input, String title, WatchContext.Past past, String none, ZoneId zone, String zoneName) {
        input.append("\n\n").append(title).append('\n');
        if (past == null) {
            input.append(none);
            return;
        }
        input.append("시각: ").append(BriefingInput.now(past.at().atZone(zone), zoneName)).append('\n')
            .append(past.text() == null ? UNREADABLE : ExternalData.wrap(past.text()));
    }


    private static String write(WatchResult result) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        root.put("state", result.state());
        root.put("notify", result.news());
        root.put("notice", result.notice());
        root.put("source", result.source());
        root.put("halt", result.halt());
        return JSON.writeValueAsString(root);
    }


    private static String optional(JsonNode root, String field) {
        JsonNode value = root.get(field);
        return value == null || !value.isString() ? null : value.asString();
    }


    private static String aad(ProactiveCheck check) {
        return "proactive_check:" + check.id() + ":result:user:" + check.userId();
    }
}
