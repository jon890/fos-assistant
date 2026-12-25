package com.bifos.assistant.connector.approval.application.port;

/**
 * 구매를 제출할 차례인지 답한다. 일마다 브라우저가 따로라 여러 일이 함께 구매할 수 있지만, 제출은 사용자마다 한 번에 하나만 한다
 * (docs/features/browser/browser-per-subtask/design.md 의 「구매와 결제」). 결제 묶음은 {@code connector.payment} 가 갖고 이 패키지가 그보다 아래라
 * 인터페이스를 둔다.
 */
public interface PurchaseSubmissionTurn {

    /**
     * 같은 사용자의 다른 구매가 제출 중이지 않은가. 사용자 줄을 잠근 트랜잭션에서 다른 읽기보다 먼저 부르고, 참이면 같은 트랜잭션에서 자기 시도를 제출 중으로 적는다.
     *
     * @param ownActionId 이번 시도의 승인 줄이나 묶음 첫 줄 번호. 아직 없으면 null
     */
    boolean free(Long userId, Long ownActionId);
}
