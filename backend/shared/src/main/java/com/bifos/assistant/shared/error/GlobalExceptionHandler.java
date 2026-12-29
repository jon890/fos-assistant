package com.bifos.assistant.shared.error;

import com.bifos.assistant.shared.contract.common.ErrorResponse;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /**
     * 형식을 JSON 으로 정해 SSE 만 받는 요청도 오류 본문을 받는다.
     *
     * <p>수준과 원인 요약은 {@link ApiExceptionLog} 가 정한다. 5xx 는 기본 ERROR, 외부 사진 서버의 HTTP 응답 실패는 WARN, 4xx 는 INFO 다. 어느 요청이 거절됐는지 알 수 있게 맞은 경로 틀(예: {@code /api/v1/chat/conversations/{conversationId}})을 함께 남긴다. 경로 안의 대화, 넘기기 id 를 로그에 남기지 않으려는 것이다. 틀이 없으면(맞은 처리기가 없는 요청) 빈 값이다.
     */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApi(ApiException ex, HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        ApiExceptionLog.log(log, "api error path=" + (pattern == null ? "" : pattern), ex);
        return ResponseEntity.status(ex.code().status())
            .contentType(MediaType.APPLICATION_JSON)
            .body(new ErrorResponse(ex.code().name(), ex.getMessage(), ex.missingToolsets(), ex.responseReason(), ex.responseReference(),
                ex.goneAttachmentIds(), ex.instructionConfirm()));
    }


    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleAgentLock(PessimisticLockingFailureException ex) {
        return ResponseEntity.status(ErrorCode.AGENT_BUSY.status())
            .body(ErrorCode.AGENT_BUSY.response("the agent is being updated"));
    }


    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
            .findFirst()
            .map(error -> error.getField() + " " + error.getDefaultMessage())
            .orElse("invalid request");
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
            .body(ErrorCode.VALIDATION_FAILED.response(message));
    }


    /**
     * 경로 변수나 요청 인자의 형식이 틀린 요청을 입력 오류로 돌려준다.
     *
     * <p>대화의 공개 식별자 자리에 UUID 가 아닌 값이 오면 여기 걸린다. 그대로 두면 500 으로 끝난다.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
            .body(ErrorCode.VALIDATION_FAILED.response(ex.getName() + " has an invalid format"));
    }


    /** 꼭 있어야 하는 요청 인자가 없는 요청을 입력 오류로 돌려준다. 카드 번호 없이 원격 화면을 여는 요청이 그 예다. 그대로 두면 500 으로 끝난다. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException ex) {
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
            .body(ErrorCode.VALIDATION_FAILED.response(ex.getParameterName() + " is required"));
    }


    /**
     * 읽을 수 없는 요청 본문을 입력 오류로 돌려준다.
     *
     * <p>enum 칸에 모르는 값이 오면 여기 걸린다. 지난 모델 단계 이름(FAST 등)으로 온 요청이 그 예다. 그대로 두면
     * 500 으로 끝난다. 본문에 비밀값이 있을 수 있어 예외 메시지를 응답에 싣지 않는다.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
            .body(ErrorCode.VALIDATION_FAILED.response("the request body is not readable"));
    }


    /**
     * multipart 상한을 넘은 요청을 입력 오류로 돌려준다.
     *
     * <p>상한은 서비스의 한 장 상한보다 조금 크게 두었다. 그보다 큰 요청이 여기 걸리며, 그대로 두면
     * 500 으로 끝나 화면이 까닭을 알 수 없다.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleUploadTooLarge(MaxUploadSizeExceededException ex) {
        log.warn("upload rejected by the multipart limit: {}", ex.getMessage());
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
            .body(ErrorCode.VALIDATION_FAILED.response("the upload is larger than the limit"));
    }


    /**
     * 경로가 받지 않는 메서드로 온 요청을 405 로 돌려준다. 받는 메서드는 {@code Allow} 헤더에 적는다.
     *
     * <p>{@code @GetMapping} 경로는 Spring 이 HEAD 도 받으므로 여기 오지 않는다. 인증 없이 닿는 POST 전용
     * 경로에 HEAD 나 GET 으로 두드린 요청이 여기 온다. 서버 결함이 아니고 훑는 요청이 자주 와서 DEBUG 로만 남긴다.
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        log.debug("method not allowed method={} supported={}", ex.getMethod(), ex.getSupportedHttpMethods());
        var supported = ex.getSupportedHttpMethods();
        return ResponseEntity.status(ErrorCode.METHOD_NOT_ALLOWED.status())
            .allow(supported == null ? new HttpMethod[0] : supported.toArray(HttpMethod[]::new))
            .body(ErrorCode.METHOD_NOT_ALLOWED.response("method " + ex.getMethod() + " is not supported"));
    }


    /**
     * 없는 경로에 온 요청이다. 서버 결함이 아니고 훑는 요청이 자주 와서 DEBUG 로만 남기고 404 로 답한다.
     *
     * <p>지운 경로(예: 대화의 provider, 모델, effort 를 직접 저장하던 경로)를 배포 전의 화면이 부를 때 500 으로 답하면 서버가
     * 고장 난 것처럼 보인다.
     */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ErrorResponse> handleNoRoute(Exception ex) {
        log.debug("no route: {}", ex.getMessage());
        return ResponseEntity.status(ErrorCode.ROUTE_NOT_FOUND.status())
            .body(ErrorCode.ROUTE_NOT_FOUND.response("no such route"));
    }


    /** 이미 쓸 수 없는 비동기 응답에는 오류 본문을 쓰지 않는다. */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void handleAsyncRequestNotUsable(AsyncRequestNotUsableException ex) {
        log.debug("async response is no longer usable: {}", ex.getMessage());
    }


    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        log.error("unexpected error", ex);
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.status())
            .body(ErrorCode.INTERNAL_ERROR.response("internal error"));
    }
}
