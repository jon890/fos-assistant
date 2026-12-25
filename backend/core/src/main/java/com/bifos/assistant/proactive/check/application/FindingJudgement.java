package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.Finding;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.FindingReason;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 모델이 고른 발견의 안전 경계를 본다. 무엇을 새로 알릴지는 모델이 정하고, 결과 블록의 {@code findings} 에 적은 것이 그 선택이다(ADR-081 의
 * 「판단 원칙 개정」). 유효한지, 이미 알렸는지, 근거가 충분한지를 여기서 다시 판정하지 않는다.
 *
 * <p>원문 주소가 {@code http} 나 {@code https} 의 절대 주소가 아니면 {@link FindingReason#NO_SOURCE} 의 「참고」 로 내린다. 바깥 글이 만든
 * 거짓 링크를 막는 경계다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FindingJudgement {

    /** 발견 하나의 원문 주소를 검사한다. */
    public static JudgedFinding judge(Finding finding) {
        if (!isHttpAbsolute(finding.sourceUrl())) {
            return new JudgedFinding(finding, FindingKind.REFERENCE, FindingReason.NO_SOURCE, null);
        }
        return new JudgedFinding(finding, FindingKind.NEW, null, finding.sourceUrl());
    }


    /**
     * 사건 실행의 발견을 한 번 더 본다(ADR-20261105 / event-watch). 「새로 알릴 것」 이어도 주제 키가 입력의 새 항목 식별자가 아니면
     * {@link FindingReason#NOT_IN_EVENT} 의 「참고」 로 내린다. 그래서 답의 「새로 알릴 것」 과 알림의 수가 같다.
     *
     * @param eventIds 입력에 실은 새 항목 식별자
     */
    public static JudgedFinding withinEvent(JudgedFinding judged, Set<String> eventIds) {
        String topicKey = judged.finding().topicKey();
        if (judged.kind() != FindingKind.NEW || (topicKey != null && eventIds.contains(topicKey))) {
            return judged;
        }
        return new JudgedFinding(judged.finding(), FindingKind.REFERENCE, FindingReason.NOT_IN_EVENT, judged.sourceUrl());
    }


    /** {@code http} 나 {@code https} 의 절대 주소이고 host 가 있다. */
    private static boolean isHttpAbsolute(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            return uri.isAbsolute()
                && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                && uri.getHost() != null;
        } catch (URISyntaxException ex) {
            return false;
        }
    }
}
