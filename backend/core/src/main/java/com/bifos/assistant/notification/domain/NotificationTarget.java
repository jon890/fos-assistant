package com.bifos.assistant.notification.domain;

import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import java.util.UUID;

/**
 * 알림을 누르면 갈 곳이다. 엔티티에는 칸으로 펼쳐 저장한다.
 *
 * @param type 갈 곳의 종류
 * @param publicId 갈 곳의 공개 식별자. 내부 번호는 화면에 내보내지 않는다. 목록 화면을 가리키는 종류
 * ({@link NotificationTargetType#list()})와 실행 기록은 비운다
 * @param executionId 실행 기록의 루트 실행 번호. 실행 기록 화면이 요청자의 실행만 열고 이미 번호로 주소를 만든다. {@code EXECUTION} 과
 * {@code RESULT_MESSAGE} 만 채운다
 */
public record NotificationTarget(NotificationTargetType type, UUID publicId, Long executionId) {

    public NotificationTarget {
        if (type == null) {
            throw new IllegalArgumentException("notification target needs type");
        }
        if (type.byExecution()) {
            if (executionId == null || publicId != null) {
                throw new IllegalArgumentException("execution target needs executionId only");
            }
        } else if (executionId != null || (publicId == null && !type.list())) {
            throw new IllegalArgumentException("notification target needs publicId except for a list or an execution");
        }
    }


    public NotificationTarget(NotificationTargetType type, UUID publicId) {
        this(type, publicId, null);
    }


    /** 그 루트 실행의 실행 기록으로 가는 갈 곳이다. */
    public static NotificationTarget execution(Long rootExecutionId) {
        return new NotificationTarget(NotificationTargetType.EXECUTION, null, rootExecutionId);
    }


    /** 그 루트 실행이 기본 대화에 남긴 결과 메시지로 가는 갈 곳이다. */
    public static NotificationTarget resultMessage(Long rootExecutionId) {
        return new NotificationTarget(NotificationTargetType.RESULT_MESSAGE, null, rootExecutionId);
    }
}
