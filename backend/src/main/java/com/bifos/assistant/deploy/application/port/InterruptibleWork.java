package com.bifos.assistant.deploy.application.port;

import java.util.Map;

/**
 * 지금 재시작하면 끊길 일을 센다. 각 기능의 {@code application} 이 구현하고 {@code deploy} 는 구현을 모른다(ADR-20261203 / deploy-intake).
 *
 * <p>많이 세면 배포가 늦어질 뿐이고 적게 세면 도는 일을 끊는다. 애매하면 센다.
 */
public interface InterruptibleWork {

    /** 종류 이름과 그 수다. 0 인 종류는 빼도 된다. 종류 이름은 운영 조회 응답에 그대로 나간다. */
    Map<String, Integer> count();
}
