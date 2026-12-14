package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.chat.nextturn.application.port.DelegationOutputClip;
import com.bifos.assistant.shared.config.LiveProperties;
import java.util.LinkedHashSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 위임 실행의 답을 실행 줄에 적을 길이로 맞춘다.
 *
 * <p>위임을 끝까지 돌린 자리와, 기동할 때 남은 위임 실행을 Hermes 의 답으로 적는 자리가 같은 규칙으로 자르게
 * 하려고 한곳에 둔다.
 */
@Component
@RequiredArgsConstructor
public class DelegationOutput implements DelegationOutputClip {

    /** 위임 답을 잘랐을 때 끝에 붙이는 한 줄이다. 읽는 쪽은 모델이다. */
    static final String TRUNCATED_NOTICE = "[답이 %d자를 넘어 뒷부분을 잘랐다]";

    private final LiveProperties<DelegationProperties> delegation;
    private final LinkedHashSet<Long> missingPurchases = new LinkedHashSet<>();


    /** 도구 호출과 답 저장은 다른 스레드에서 한다. 취소나 실패로 답을 쓰지 않은 실행도 무한히 남기지 않는다. */
    public synchronized void purchaseNotGranted(Long executionId) {
        missingPurchases.add(executionId);
        if (missingPurchases.size() > 1024) {
            missingPurchases.removeFirst();
        }
    }


    /** 모델이 거절 사유를 빠뜨려도 대화하는 비서가 볼 수 있도록 자르기 전에 결과 맨 앞에 붙인다. */
    public synchronized String withPurchaseResult(Long executionId, String output) {
        return missingPurchases.remove(executionId)
            ? "purchase_not_granted: 이 일에는 구매 맡김이 없어 주문 준비를 하지 못했다.\n" + (output == null ? "" : output)
            : output;
    }


    /**
     * 위임 답을 상한까지 자르고 잘렸다는 한 줄을 붙인다. 답이 null 이면 빈 글이다.
     *
     * <p>상한 자리에서 대리 쌍이 갈리면 그 앞에서 자른다. 반쪽 글자가 남으면 저장과 JSON 쓰기에서 깨진다.
     */
    @Override
    public String clip(String output) {
        if (output == null) {
            return "";
        }
        int max = delegation.current().outputMaxChars();
        if (output.length() <= max) {
            return output;
        }
        int end = max > 0 && Character.isHighSurrogate(output.charAt(max - 1)) ? max - 1 : max;
        return output.substring(0, end) + "\n\n" + String.format(TRUNCATED_NOTICE, max);
    }


    /** 멈춘 위임 실행이 그때까지 받은 답이다. 받은 답이 없으면 null 이라 실행 줄의 답을 비워 둔다. */
    @Override
    public String partial(String output) {
        return output == null || output.isBlank() ? null : clip(output);
    }
}
