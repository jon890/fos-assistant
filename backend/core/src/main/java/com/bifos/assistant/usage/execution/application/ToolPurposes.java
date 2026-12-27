package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionStepRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Control Plane 브라우저 도구가 받은 조작 목적을 그 도구의 끝 사건 줄에 적는다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」).
 *
 * <p>Hermes 의 시작 사건은 인자 가운데 주요 인자 하나만 보내 사건 스트림이 목적을 받지 못한다. 그래서 MCP 도구가 받은 목적을 호출 번호로 맡겨 두고, 사건을
 * 받는 쪽이 그 호출의 끝 줄을 저장한 뒤 그 줄에 적는다. 사이트 이름 기록({@code BrowserToolSites})과 같은 길이다. 맡겨 두는 표는 프로세스 안에 최근
 * {@value #MAX_ENTRIES} 건만 둔다.
 *
 * <p>목적은 모델이 쓴 글이라 비밀값 규칙과 개인 식별 값 형식으로 가린 뒤 {@value #LIMIT} 자에서 자르고, 사용자 데이터 key 로 암호화한다(ADR-20261008 /
 * data-encryption). AAD 는 {@code execution_event:<사건 줄 번호>:purpose:user:<실행 주인>} 이다. KEK 가 없는 설치는 평문이다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ToolPurposes {

    /** 저장하는 목적의 최대 글자 수(코드 포인트)다. 넘으면 잘라 끝에 말줄임표를 붙인다. */
    public static final int LIMIT = 80;

    static final int MAX_ENTRIES = 1000;

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final String ELLIPSIS = "…";

    private final ExecutionStepRepository steps;
    private final TextCipher cipher;
    private final TransactionTemplate transactions;

    private final Map<String, String> pending = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_ENTRIES;
        }
    };


    /**
     * 그 실행의 그 호출이 받은 목적을 가리고 잘라 끝 사건이 올 때까지 맡긴다. 번호가 비었거나 목적이 비면 맡기지 않는다. 호출 번호는 모델 쪽이 만들 수 있어 실행
     * 번호와 함께 찾는다.
     */
    public void record(Long executionId, String toolCallId, String purpose) {
        String clean = clean(purpose);
        if (executionId == null || toolCallId == null || toolCallId.isBlank() || clean == null) {
            return;
        }
        synchronized (pending) {
            pending.put(key(executionId, toolCallId), clean);
        }
    }


    /**
     * 사건 줄을 저장한 직후 부른다. 도구 끝 줄이고 그 호출의 목적이 맡겨져 있으면 꺼내 그 줄에 적는다. 실패해도 던지지 않는다. 사건 저장과 대화를 건드리지 않기
     * 위해서다.
     */
    public void afterSaved(AgentExecution execution, ExecutionEvent saved) {
        if (saved.id() == null || saved.eventType() != ExecutionEventType.TOOL_COMPLETED || saved.toolCallId() == null
            || execution == null || execution.userId() == null) {
            return;
        }
        String purpose;
        synchronized (pending) {
            purpose = pending.remove(key(saved.executionId(), saved.toolCallId()));
        }
        if (purpose == null) {
            return;
        }
        try {
            // 사건을 받는 스레드는 트랜잭션 없이 부르므로 쓰기 하나만 감싼다. 실패하면 이 쓰기만 되돌린다.
            if (!cipher.enabled()) {
                transactions.executeWithoutResult(status -> steps.recordPurpose(saved.id(), purpose, null));
                return;
            }
            SealedText sealed = cipher.seal(execution.userId(), aad(saved.id(), execution.userId()), purpose)
                .orElseThrow(() -> new IllegalStateException("purpose encryption is not enabled"));
            transactions.executeWithoutResult(status -> steps.recordPurpose(saved.id(), sealed.content(), sealed.keyId()));
        } catch (RuntimeException ex) {
            log.warn("조작 목적을 사건 줄에 적지 못했다 executionId={}", saved.executionId(), ex);
        }
    }


    /** 사건 줄에 적힌 목적을 푼다. 목적이 없거나 풀지 못하면 빈 값이다. */
    Optional<String> open(Long eventId, Long ownerUserId, String text, Long keyId) {
        if (text == null) {
            return Optional.empty();
        }
        if (keyId == null) {
            return Optional.of(text);
        }
        if (ownerUserId == null) {
            return Optional.empty();
        }
        Optional<String> opened = cipher.open(keyId, ownerUserId, aad(eventId, ownerUserId), text);
        if (opened.isEmpty()) {
            log.warn("조작 목적을 풀지 못했다 eventId={}", eventId);
        }
        return opened;
    }


    /** 목적을 한 줄로 줄이고 가린 뒤 {@link #LIMIT} 자에서 자른다. 비면 null 이다. 가린 뒤에 잘라야 자른 끝에 값의 일부가 남지 않는다. */
    static String clean(String purpose) {
        if (purpose == null) {
            return null;
        }
        String line = WHITESPACE.matcher(purpose).replaceAll(" ").strip();
        if (line.isEmpty()) {
            return null;
        }
        String masked = PersonalDataPatterns.mask(ToolDetailRedactor.redactPlain(line));
        if (masked.codePointCount(0, masked.length()) <= LIMIT) {
            return masked;
        }
        return masked.substring(0, masked.offsetByCodePoints(0, LIMIT - 1)).stripTrailing() + ELLIPSIS;
    }


    private static String key(Long executionId, String toolCallId) {
        return executionId + "\n" + toolCallId;
    }


    private static String aad(Long eventId, Long ownerUserId) {
        return "execution_event:" + eventId + ":purpose:user:" + ownerUserId;
    }
}
