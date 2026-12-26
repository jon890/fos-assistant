package com.bifos.assistant.feedback.domain.type;

import java.util.UUID;

/**
 * 사건이 가리키는 제안의 종류와 그 열쇠의 머리다. 열쇠는 {@code <머리>:<식별자>} 모양이다.
 */
public enum FeedbackSubjectType {
    /** 에이전트가 제안한 할 일. 열쇠는 {@code follow_up:<공개 식별자>} 다. */
    FOLLOW_UP("follow_up"),
    /** 에이전트가 제안한 개인 Memory. 열쇠는 {@code memory:<번호>} 다. */
    MEMORY("memory"),
    /** 커넥터 쓰기의 승인 줄. 열쇠는 {@code connector_action:<공개 식별자>} 다. */
    CONNECTOR_ACTION("connector_action"),
    /** 먼저 살펴보기 한 번. 보고를 보였거나 자동 실행이 끝났다. 열쇠는 {@code proactive_check:<번호>} 다. */
    CHECK("proactive_check"),
    /**
     * 옛 살펴보기의 「새로 알릴 것」 발견 하나다. 발견 반응 단추와 그 API 를 지웠지만, 저장된 사건 줄이 남아 있을 수 있어 이름은 지우지
     * 않는다. 열쇠는 {@code check_finding:<번호>} 다.
     */
    CHECK_FINDING("check_finding"),
    /**
     * 옛 행동 정책 판정의 반응이다. 판정 테이블과 쓰는 코드는 지웠지만, 저장된 사건 줄이 남아 있을 수 있어 이름은 지우지 않는다. 열쇠는
     * {@code autonomy_decision:<번호>} 다.
     */
    AUTONOMY_DECISION("autonomy_decision"),
    /**
     * 지운 지금 화면의 항목 가운데 제안이 아닌 것(실패한 대화, 맡긴 일, 보고, 최근 대화)과, 그 화면에서 보이고 열린 기록이다. 판정과 쓰는
     * 코드는 지웠지만, 저장된 사건 줄이 남아 있을 수 있어 이름은 지우지 않는다. 열쇠는 그 화면의 {@code itemKey} 다.
     */
    ATTENTION_ITEM("attention_item"),
    /**
     * 할 일 보드 대기 카드에서 숨기거나 다시 시킨 멈춤 하나다(docs/features/agent/task-catalog/design.md 의 「숨기기와 시작 기록(PR3)」). 열쇠는
     * {@code task_catalog_stop:<멈춤 열쇠>} 이고 카드 열쇠는 {@code TASK_CATALOG} 다. 제안의 흐름이 아니라 replay 읽기 모델에서 뺀다.
     */
    TASK_CATALOG_STOP("task_catalog_stop"),
    /**
     * 할 일 화면 추천 탭의 비서 제안 하나를 숨기거나 시작한 근거다(docs/features/agent/task-catalog/design.md 의 「숨기기와 시작 기록(PR3)」). 열쇠는
     * {@code task_catalog_basis:<근거 해시 앞 32자>} 이고 카드 열쇠는 {@code TASK_CATALOG} 다. 근거 글은 담지 않는다. 제안의 흐름(할 일과 기억 제안)이 아니라
     * replay 읽기 모델에서 뺀다.
     */
    TASK_CATALOG_BASIS("task_catalog_basis"),
    /**
     * 할 일 끝내기 확인 카드 한 장이다(docs/features/proactive/follow-up-confirm-card/design.md 의 「카드 저장」). 열쇠는
     * {@code follow_up_confirm:<답 루트 실행 번호>:<할 일 공개 식별자>} 다. 카드가 생김({@code SURFACED})과 그대로 둠({@code DISMISSED}) 두
     * 사건만 남기고 제목과 글은 담지 않는다. 누르지 않은 카드가 대화에 계속 남도록 보관 기간 정리에서 빼고, 제안의 흐름이 아니라 replay 읽기
     * 모델에서도 뺀다.
     */
    FOLLOW_UP_CONFIRM("follow_up_confirm"),
    /**
     * 사용자가 대화에서 부탁해 비서가 내린 제안 하나다(docs/features/proactive/attention/flow.md 의 「대화에서 시작한 제안」). 열쇠는
     * {@code follow_up_started:<답 루트 실행 번호>:<할 일 공개 식별자>} 다. 내림({@code SURFACED})과 되돌림({@code RESTORED}) 두 사건만 남기고 제목은
     * 담지 않는다. 받아들임 반응은 {@code FOLLOW_UP} 에 따로 남는다.
     */
    FOLLOW_UP_STARTED("follow_up_started");


    private final String prefix;


    FeedbackSubjectType(String prefix) {
        this.prefix = prefix;
    }


    public String key(String id) {
        return prefix + ":" + id;
    }


    public String key(Long id) {
        return key(String.valueOf(id));
    }


    public String key(UUID id) {
        return key(String.valueOf(id));
    }


    /** 열쇠의 머리로 종류를 찾는다. 모르는 머리면 null 이다. */
    public static FeedbackSubjectType ofKey(String subjectKey) {
        if (subjectKey == null) {
            return null;
        }
        for (FeedbackSubjectType type : values()) {
            if (subjectKey.startsWith(type.prefix + ":")) {
                return type;
            }
        }
        return null;
    }
}
