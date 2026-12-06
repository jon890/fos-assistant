package com.bifos.assistant.connector.financial.config;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 금융 실행의 운영 관문이다. 기본값은 모두 닫힌 쪽이다.
 *
 * <p>값은 기동 때 한 번 읽는다. 바꾸려면 운영 값을 고치고 재기동한다.
 * 허용 목록이 비었거나 key 파일이 없으면 닫혀 있다.
 *
 * @param allowedAccounts 주문할 수 있는 계좌와 그 계좌를 쓰는 사용자. 항목은 {@code <계좌 순번>:<사용자 메일>} 이고 한 계좌는 한 번만 적는다.
 * 실행 scope 의 값이 목록의 계좌와 글자 그대로 같고 그 항목의 메일이 줄 주인의 메일이어야 한다. 메일은 대소문자를 가리지 않는다. 비면 아무 계좌도 주문하지 못한다
 * @param digestKeyFile 금융 줄의 DB 해시 칸을 keyed hash 하는 key 파일. 없거나 읽지 못하면 금융 관문이 닫힌다
 * @param finalPurchaseEnabled 최종 승인 카드가 연결된 주문서에서 결제를 제출할 수 있는가
 */
@Validated
@ConfigurationProperties(prefix = "assistant.connector.financial")
public record ConnectorFinancialProperties(
    @DefaultValue List<String> allowedAccounts,
    @DefaultValue("") String digestKeyFile,
    @DefaultValue("false") boolean finalPurchaseEnabled) {


    private static final String ACCOUNT = "[0-9]{1,19}";
    private static final String EMAIL = "[^\\s:@]+@[^\\s:@]+";

    /**
     * 형식이 틀린 허용 목록 항목과 두 번 나온 계좌는 기동을 멈춘다.
     * 값 원문을 메시지에 넣으면 메일과 계좌 순번이 기동 로그에 남으므로 넣지 않는다.
     */
    @ConstructorBinding
    public ConnectorFinancialProperties {
        allowedAccounts = allowedAccounts == null ? List.of() : List.copyOf(allowedAccounts);
        var accounts = new HashSet<String>();
        for (String entry : allowedAccounts) {
            int separator = entry == null ? -1 : entry.indexOf(':');
            if (separator < 0 || !entry.substring(0, separator).matches(ACCOUNT) || !entry.substring(separator + 1).matches(EMAIL)) {
                throw new IllegalStateException("assistant.connector.financial.allowed-accounts entries must be <account>:<email>");
            }
            if (!accounts.add(entry.substring(0, separator))) {
                throw new IllegalStateException("assistant.connector.financial.allowed-accounts must list each account once");
            }
        }
    }


    public ConnectorFinancialProperties(List<String> allowedAccounts, String digestKeyFile) {
        this(allowedAccounts, digestKeyFile, false);
    }


    /**
     * 그 계좌를 쓰는 사용자의 메일이다. 목록에 없으면 빈 값이다.
     *
     * <p>계좌 순번은 글자 그대로 견준다. 앞의 0 만 다른 표기도 다른 계좌다. 실행 scope 의 값을 바꾸지 않고 적은 그대로 맞춘다.
     */
    public Optional<String> ownerOf(String account) {
        if (account == null) {
            return Optional.empty();
        }
        return allowedAccounts.stream()
            .filter(entry -> entry.substring(0, entry.indexOf(':')).equals(account))
            .map(entry -> entry.substring(entry.indexOf(':') + 1))
            .findFirst();
    }
}
