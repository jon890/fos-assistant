package com.bifos.assistant.shared.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Hermes 실행이나 승인한 외부 호출을 새로 여는 사람과 관리자의 요청이다. 배포 중 받지 않는 동안 본문을 처리하기 전에
 * {@code SERVICE_UPDATING}(409)으로 거절한다(무중단 배포 스펙 REQ1).
 *
 * <p>표시만 하고 거절은 {@code deploy.presentation.OpensRunInterceptor} 가 한다. 관리자 controller 도 붙이므로 모든 층이 쓰는 {@code shared} 에 둔다. 붙일 메서드는 설계의 표가 정한다. 중지, 조회, 대기 글 삭제, 돌던 에이전트의 도구 호출에는 붙이지 않는다.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface OpensRun {
}
