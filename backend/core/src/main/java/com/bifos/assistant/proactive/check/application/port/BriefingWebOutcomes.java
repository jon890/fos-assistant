package com.bifos.assistant.proactive.check.application.port;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import java.util.List;
import java.util.Map;

/**
 * 브리핑 한 번이 웹 서비스마다 어떻게 끝났는지 묻는 포트다(docs/features/proactive/briefing-personalization/design.md 의 「서비스마다의 시간과 결과(PR3)」).
 *
 * <p>결과는 브라우저 도구의 범위 판정({@code mcp})이 루트 실행마다 메모리에 든다. {@code proactive} 가 {@code mcp} 를 부를 수 없어 포트로 두고 범위 판정이
 * 구현한다.
 */
public interface BriefingWebOutcomes {

    /**
     * 그 루트 실행의 결과를 꺼내고 그 실행의 판정 메모리를 지운다. 지금 화면이 그 루트가 연 화면이면 빈 화면으로 보낸다. 브리핑이 끝날 때(성공, 실패, 멈춤 모두) 한 번
     * 부른다. 한 번도 브라우저 도구를 부르지 않은 실행은 모두 {@link Outcome#NOT_READ} 다.
     *
     * @return 웹 서비스 번호마다의 결과. {@code services} 의 번호가 모두 들어 있다
     */
    Map<String, Outcome> finish(Long userId, Long rootExecutionId, List<Web> services);


    /** 웹 서비스 하나의 결과다. 뒤에 일어난 읽음과 로그인 필요가 앞의 것을 덮는다. */
    enum Outcome {
        /** 읽지 못했다. 열지 않았거나, 시간 상한을 넘었거나, 열기나 읽기가 실패했다. */
        NOT_READ,
        /** 그 서비스 사이트의 화면을 읽었다. */
        READ,
        /** 로그인이 풀려 사람이 로그인해야 한다. */
        LOGIN_REQUIRED
    }
}
