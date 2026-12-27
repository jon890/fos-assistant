package com.bifos.assistant.chat.delivery.application.dto;

import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.context.application.dto.ContextItem;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;

/**
 * 자동 turn 으로 전할 결과 하나다.
 *
 * <p>{@code input} 에 결과 본문이, {@code notice} 에 결과를 가리키는 글이 들어 있어 {@link #toString()} 은 {@code key} 와 글자
 * 수와 항목의 출처와 참조만 낸다.
 *
 * @param key 그 결과를 낸 쪽이 전했다고 적을 때 쓰는 이름
 * @param notice 대화에 남기는 알림 줄의 글. null 이면 알림 줄을 만들지 않는다(일의 결과 답)
 * @param input Hermes 입력에 넣을 단락. 본문은 여기에만 싣고 알림 줄에는 싣지 않는다
 * @param item 그 결과의 문맥 항목(ADR-071). 제목과 본문은 비어 있다. 비어 있으면 그 결과의 참조를 실행에 남기지 않는다
 * @param unattended 결과가 사람이 없는 실행(예약 작업 turn)에서 나왔다. 참이면 그 결과를 전하는 자동 turn 도 사람이 없는 실행이다
 * @param noticeStatus 결과 도착 줄에 그릴 상태({@code SUCCEEDED}, {@code FAILED}). 비면 글만 그린다(ADR-20261117 / native-delegation-wake)
 * @param fromUnattendedWork 사람이 시작하지 않은 일에서 나온 결과다. {@code unattended} 와 달리 질문을 올려 따로 돈 일과 로그인 뒤 이어 간 일도 안다. 이 결과를
 * 전하는 답이 습관 문서를 받는지에만 쓴다. 밝히지 않으면 참이다
 * @param viewOnly 바깥 서비스를 보기만 하는 실행에서 나온 결과다. 이 결과를 전하는 답도 보기만 한다
 * @param evaluation 품질 평가의 실행에서 나온 결과다. 이런 결과만 전하는 답도 평가다
 * @param followedExecutionId 그 일을 맡기거나 승인을 청한 실행. 이 결과를 전하는 답이 그 실행의 AI 계정으로 돈다. 모르면 null 이다
 * @param accepted 그 일을 받을 때 정한 AI 계정. {@code followedExecutionId} 보다 먼저 본다. 계정마다 묶을 때는 보지 않아 결과를 하나씩 따로 전하는 출처만 채운다. 없으면
 * null 이다
 */
public record AutoTurnResult(
    String key, String notice, String input, ContextItem item, boolean unattended, String noticeStatus, boolean memoryReadOnly,
    boolean fromUnattendedWork, boolean viewOnly, boolean evaluation, Long followedExecutionId,
    AcceptedAccount accepted) {

    public AutoTurnResult(String key, String notice, String input, ContextItem item, boolean unattended, String noticeStatus) {
        this(key, notice, input, item, unattended, noticeStatus, false, true, false, false, null, null);
    }


    /** 결과를 낸 실행의 출처를 적은 새 값을 낸다. */
    public AutoTurnResult withOrigin(RunOrigin origin) {
        return new AutoTurnResult(key, notice, input, item, unattended, noticeStatus, memoryReadOnly, origin.fromUnattendedWork(), origin.viewOnly(),
            origin.evaluation(), followedExecutionId, accepted);
    }


    /** 이 결과를 전하는 답이 AI 계정을 따를 실행을 적은 새 값을 낸다. */
    public AutoTurnResult following(Long executionId) {
        return new AutoTurnResult(key, notice, input, item, unattended, noticeStatus, memoryReadOnly, fromUnattendedWork, viewOnly, evaluation,
            executionId, accepted);
    }


    /** 문맥 항목이 없는 결과다. 실행에 참조를 남기지 않는다. */
    public AutoTurnResult(String key, String notice, String input) {
        this(key, notice, input, null);
    }


    /** 사람이 승인한 뒤의 결과처럼 사람이 없는 실행이 아니고 상태를 그리지 않는 결과다. */
    public AutoTurnResult(String key, String notice, String input, ContextItem item) {
        this(key, notice, input, item, false, null);
    }


    /** 본문과 알림 줄의 글이 로그에 남지 않게 key 와 글자 수와 항목의 출처와 참조만 낸다. */
    @Override
    public String toString() {
        return "AutoTurnResult[key=" + key
            + ", noticeChars=" + (notice == null ? 0 : notice.length())
            + ", inputChars=" + (input == null ? 0 : input.length())
            + ", item=" + (item == null ? "null" : item.source() + ":" + item.ref())
            + ", unattended=" + unattended
            + ", noticeStatus=" + noticeStatus
            + ", fromUnattendedWork=" + fromUnattendedWork
            + ", viewOnly=" + viewOnly
            + ", evaluation=" + evaluation
            + "]";
    }
}
