package com.bifos.assistant.deploy.presentation;

import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.shared.web.OpensRun;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

/**
 * {@link OpensRun} 요청이 받지 않는 동안이면 본문을 처리하기 전에 거절하고, 받으면 입장권을 쥔 채 요청을 처리한다(무중단 배포 설계 「경합」).
 *
 * <p>입장권은 요청이 끝날 때 닫는다. 스트림 응답은 비동기 처리가 끝날 때 닫는다. 그동안 요청이 연 turn 은 turn 자리와 실행 줄로도 잡힌다.
 */
@Component
@RequiredArgsConstructor
class OpensRunInterceptor implements AsyncHandlerInterceptor {
    private static final String ATTRIBUTE = OpensRunInterceptor.class.getName() + ".admission";

    private final DeployIntake intake;


    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (request.getDispatcherType() == DispatcherType.ASYNC
            || !(handler instanceof HandlerMethod method)
            || !method.hasMethodAnnotation(OpensRun.class)) {
            return true;
        }
        Admission admission = intake.admitRequest()
            .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_UPDATING, "the service is updating"));
        request.setAttribute(ATTRIBUTE, admission);
        return true;
    }


    @Override
    public void afterConcurrentHandlingStarted(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (request.getAttribute(ATTRIBUTE) instanceof Admission admission && request.isAsyncStarted()) {
            // 비동기 처리는 정상 끝, 오류, 시간 초과 어느 쪽이든 이 리스너를 부른다. 다시 디스패치되지 않아도 입장권이 남지 않는다.
            request.getAsyncContext().addListener(new AsyncListener() {
                @Override
                public void onComplete(AsyncEvent event) {
                    admission.close();
                }


                @Override
                public void onTimeout(AsyncEvent event) {
                    admission.close();
                }


                @Override
                public void onError(AsyncEvent event) {
                    admission.close();
                }


                @Override
                public void onStartAsync(AsyncEvent event) {
                    // 다시 시작해도 같은 입장권이다.
                }
            });
        }
    }


    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (request.getAttribute(ATTRIBUTE) instanceof Admission admission && !request.isAsyncStarted()) {
            admission.close();
        }
    }
}
