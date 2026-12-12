package com.bifos.assistant.proactive.check.application.port;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 브라우저 범위 판정이 어느 웹 서비스가 범위인지 묻는 포트다(docs/features/proactive/briefing-personalization/design.md 의 「브리핑 트리의 브라우저 경계(PR3)」).
 *
 * <p>범위 판정은 {@code mcp} 에 있고 웹 서비스는 {@code task} 의 브리핑 줄에 있다. {@code mcp} 가 {@code task} 를 부를 수 없어 포트로 두고 {@code task} 가
 * 구현한다.
 */
public interface BriefingWebServices {

    /** 그 사용자의 켜진 웹 서비스다. 더한 순서다. 브리핑 줄이 없거나 칸을 풀지 못하면 비어 있다. */
    List<Web> enabled(Long userId);


    /**
     * 그 루트 실행이 브리핑 답의 로그인 줄에서 [이어 하기] 로 연 읽기 turn(과 그 turn 의 로그인 카드를 마치고 이어 가는 turn)이면 그 범위다. 아니면 빈 값이다.
     * 그사이 웹 서비스를 지웠거나 껐어도 범위는 돌려주고 그 서비스만 뺀다. 읽기 turn 이 보통 대화의 권한으로 풀리지 않게 하려는 것이다. 실행 번호를 적지 못한
     * 실행도 서비스가 빈 범위다.
     */
    Optional<ResumeScope> resumed(Long userId, Long rootExecutionId);


    /** [이어 하기] 읽기 turn 이 그 웹 서비스의 로그인 화면이 아닌 화면을 읽었다. 그 서비스의 「로그인 필요」 표시를 지운다. */
    void readAgain(Long userId, String webId);


    /** 서비스마다의 시간 상한과 자리 기다림이다. */
    /** 브리핑이 읽은 결과로 「로그인 필요」 표시를 고친다. 값이 참이면 켜고 거짓이면 끈다. 그사이 지운 항목은 건너뛴다. */
    void markLogin(Long userId, Map<String, Boolean> loginRequired);


    Limits limits();


    /**
     * @param readLimit 서비스 하나를 읽는 시간 상한. 그 서비스의 첫 열기 시도부터 센다
     * @param capacityWait 브라우저를 켤 자리가 없을 때 한 번의 열기가 기다리는 상한
     */
    record Limits(Duration readLimit, Duration capacityWait) {
    }

    /**
     * [이어 하기] 읽기 turn 의 범위다.
     *
     * @param services 읽을 웹 서비스. 로그인 줄 여럿의 [이어 하기] 가 한 turn 으로 합쳐지면 여럿이다. 지웠거나 껐거나 실행 번호를 적지 못했으면 비어 있고
     * 그 실행의 브라우저 도구는 모두 거절한다
     */
    record ResumeScope(List<Web> services) {
    }
}
