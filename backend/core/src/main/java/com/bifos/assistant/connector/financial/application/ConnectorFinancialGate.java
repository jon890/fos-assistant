package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.config.ConnectorFinancialProperties;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 준비, 승인, claim 이 함께 지나는 금융 실행의 운영 관문이다.
 * key 파일과 계좌 허용 목록을 확인한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorFinancialGate {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<ActionStatus> OPEN = Set.of(ActionStatus.PENDING, ActionStatus.EXECUTING, ActionStatus.UNKNOWN,
        ActionStatus.WAITING);
    private final LiveProperties<ConnectorFinancialProperties> properties;
    private final ConnectorActionExecutionRepository contents;
    private final FinancialDigest digest;
    private final AppUserRepository users;


    /**
     * 기동 때 관문 상태를 값 없이 한 줄 남긴다. 거절은 어느 검사에 걸렸는지 밝히지 않으므로 소유자가 무엇을 채울지 여기서 본다.
     * key 도 이때 처음 읽어 재기동 전까지 쓴다.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void logState() {
        var current = properties.current();
        log.info("financial gate: digestKey={}, allowedAccounts={}",
            digest.available() ? "readable" : "missing", current.allowedAccounts().size());
    }


    /**
     * keyed hash key 를 읽을 수 있고, 지금 protocol 과 지금 key 로 만들지 않은 열린 줄이 없어야 열린다.
     * key 파일이 운영에서 금융을 여는 마지막 잠금이다. key 를 바꾸면 이전 key 의 PENDING, EXECUTING, UNKNOWN 이 남은 동안 닫힌다.
     */
    public void requireOpen() {
        require(digest.available()
            && !contents.existsOpenOutside(ConnectorExecutionSnapshot.PROTOCOL, digest.currentPrefix(), OPEN));
    }


    /**
     * 실행 scope 의 값이 모두 허용 목록의 계좌이고 그 항목의 메일이 그 사용자의 메일이어야 한다. 금융 scope 는 계좌 하나만 담는다.
     * 사용자가 없으면 닫는다.
     */
    public void requireAccounts(Long userId, Collection<String> scopeValues) {
        var settings = properties.current();
        String email = userId == null ? null : users.findById(userId).map(AppUser::email).orElse(null);
        require(email != null && !scopeValues.isEmpty() && scopeValues.stream().allMatch(value -> settings.ownerOf(value)
            .filter(owner -> owner.toLowerCase(Locale.ROOT).equals(email.toLowerCase(Locale.ROOT))).isPresent()));
    }


    /** 저장한 scope 원문의 값을 허용 목록과 그 사용자에 대조한다. */
    public void requireScope(Long userId, String scopeJson) {
        JsonNode scope = JSON.readTree(scopeJson);
        require(scope.isObject());
        var values = new ArrayList<String>();
        scope.properties().forEach(entry -> {
            require(entry.getValue().isString());
            values.add(entry.getValue().stringValue());
        });
        requireAccounts(userId, values);
    }


    private static void require(boolean condition) {
        if (!condition) {
            throw closed();
        }
    }


    static ApiException closed() {
        return new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "financial execution closed");
    }
}
