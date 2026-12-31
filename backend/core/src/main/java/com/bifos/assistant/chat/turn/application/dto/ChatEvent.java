package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.domain.InternalValuePolicy;
import com.bifos.assistant.usage.execution.domain.ToolDetailPolicy;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 대화 한 turn 이 도는 동안 화면으로 보내는 사건이다.
 *
 * @param conversationId 대화의 공개 식별자. 대화 번호는 화면에 내보내지 않는다
 * @param code {@code error} 사건의 오류 코드. 도구 완료 사건이면 Control Plane 이 막아 실행하지 않은 호출일 때만 {@link #BLOCKED} 다
 * @param phase 도구나 하위 에이전트 사건의 시작 또는 완료 단계
 * @param durationMs 완료 사건의 걸린 시간
 * @param failed 완료 사건의 실패 여부
 * @param subagentId 하위 에이전트 사건의 짝을 맞추는 번호
 * @param goal 하위 에이전트의 목표. 없으면 Hermes 의 설명
 * @param model 하위 에이전트의 모델
 * @param inputTokens 하위 에이전트의 입력 토큰
 * @param outputTokens 하위 에이전트의 출력 토큰
 * @param alreadyStreamed Hermes가 중간 안내의 일부를 delta로 전달했다고 알렸는가
 * @param streamedPrefixLength 파서가 안내로 확인한 직전 delta 구간의 UTF-16 길이
 * @param interimId 실행 안에서 중간 안내의 재수신을 가려낼 식별자
 * @param delegation {@code delegation} 사건의 맡긴 줄. 다른 사건은 null
 * @param deliveredResults 위임 결과 알림 줄의 {@code system} 사건이 싣는 그 줄이 전한 결과. 다른 사건은 null
 * @param steer {@code steer} 사건이 싣는 말풍선의 상태와 자식 종류. 다른 사건은 null
 * @param nativeResult Hermes 내장 위임 결과 알림 줄의 {@code system} 사건이 싣는 결과 상태. 다른 사건은 null
 * @param connector 플러그인 도구의 {@code tool} 사건이 싣는 서비스 이름과 도구 제목. 플러그인 선언의 공개 정보라 누구에게나 싣는다.
 * 다른 사건과 플러그인을 찾지 못한 도구는 null
 * @param notice 기본 대화의 알림 줄인 {@code system} 사건이 싣는 그 알림의 종류와 갈 곳. 다른 사건은 null
 * @param parts 대기 글로 연 turn 의 {@code user} 사건이 싣는 글마다의 경계(instant-bubble 설계). 다른 사건은 null
 * @param continuesMessageId 로그인을 마치고 이어 가는 turn 의 {@code started} 사건이 담는 이어 간 답의 번호(multi-task-card 설계 「비서의 먼저 로그인(PR4)」).
 * 다른 사건은 null
 * @param goneAttachmentIds 하루 정리로 지워 보내지 못한 첨부 번호. {@code ATTACHMENT_GONE} 의 {@code error} 사건만 담는다
 * @param detailKind {@code browser_turn_wait} 의 끝 {@code tool} 사건이 담는 기다리는 까닭({@code browser_human}, {@code browser_other},
 * {@code browser_held}, {@code browser_gave_up}). 다른 사건은 null(browser-lock 설계 「PR2 화면과 API」)
 * @param detailConversationId {@code detailKind} 가 {@code browser_held} 일 때 화면을 붙잡은 일의 대화 공개 번호. 요청자가 열 수 없으면 null
 * @param detailConversationTitle 붙잡은 대화의 열 수 있는 제목. 위 공개 번호와 함께 진행 중 사건에만 싣고 없으면 null
 * @param shownDetail 도구 사건의 작업 과정 줄에 붙여도 되는 덧붙임. {@link #forViewer} 가 {@link ToolDetailPolicy#shown} 으로 채운다. 역할과 상관없이 가린 값이다
 * @param appliedSkillName 이 turn 이 스킬 커맨드로 적용한 스킬 이름이다. {@code started} 사건만 담아, 답이 도는 동안에도 말풍선에 스킬 표시를 그리게 한다. 적용한 스킬이 없으면 null
 */
public record ChatEvent(
    String type,
    String text,
    String toolName,
    String detail,
    UUID conversationId,
    Long messageId,
    Long executionId,
    String code,
    String message,
    String phase,
    Long durationMs,
    Boolean failed,
    String subagentId,
    String goal,
    String model,
    Long inputTokens,
    Long outputTokens,
    Boolean alreadyStreamed,
    Integer streamedPrefixLength,
    String interimId,
    DelegationLine delegation,
    List<DelegationLine> deliveredResults,
    SteerView steer,
    NativeResultView nativeResult,
    ConnectorToolName connector,
    RoomNoticeLink notice,
    List<SentParts.Part> parts,
    Long continuesMessageId,
    List<Long> goneAttachmentIds,
    String detailKind,
    UUID detailConversationId,
    String shownDetail,
    String appliedSkillName,
    String detailConversationTitle) {

    public ChatEvent(String type, String text, String toolName, String detail, UUID conversationId,
        Long messageId, Long executionId, String code, String message, String phase, Long durationMs, Boolean failed,
        String subagentId, String goal, String model, Long inputTokens, Long outputTokens, Boolean alreadyStreamed,
        Integer streamedPrefixLength, String interimId, DelegationLine delegation, List<DelegationLine> deliveredResults,
        SteerView steer, NativeResultView nativeResult, ConnectorToolName connector, RoomNoticeLink notice,
        List<SentParts.Part> parts, Long continuesMessageId, List<Long> goneAttachmentIds, String detailKind,
        UUID detailConversationId, String shownDetail, String appliedSkillName) {
        this(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs, failed,
            subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId, delegation,
            deliveredResults, steer, nativeResult, connector, notice, parts, continuesMessageId, goneAttachmentIds, detailKind,
            detailConversationId, shownDetail, appliedSkillName, null);
    }


    public ChatEvent(String type, String text, String toolName, String detail, UUID conversationId,
        Long messageId, Long executionId, String code, String message,
        String phase, Long durationMs, Boolean failed, String subagentId, String goal, String model,
        Long inputTokens, Long outputTokens, Boolean alreadyStreamed, Integer streamedPrefixLength, String interimId,
        DelegationLine delegation, List<DelegationLine> deliveredResults, SteerView steer, NativeResultView nativeResult,
        ConnectorToolName connector, RoomNoticeLink notice, List<SentParts.Part> parts, Long continuesMessageId) {
        this(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId,
            delegation, deliveredResults, steer, nativeResult, connector, notice, parts, continuesMessageId, null, null, null, null, null);
    }


    public ChatEvent(String type, String text, String toolName, String detail, UUID conversationId,
        Long messageId, Long executionId, String code, String message,
        String phase, Long durationMs, Boolean failed, String subagentId, String goal, String model,
        Long inputTokens, Long outputTokens, Boolean alreadyStreamed, Integer streamedPrefixLength, String interimId,
        DelegationLine delegation, List<DelegationLine> deliveredResults, SteerView steer, NativeResultView nativeResult,
        ConnectorToolName connector, RoomNoticeLink notice, List<SentParts.Part> parts) {
        this(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId,
            delegation, deliveredResults, steer, nativeResult, connector, notice, parts, null);
    }


    public ChatEvent(String type, String text, String toolName, String detail, UUID conversationId,
        Long messageId, Long executionId, String code, String message,
        String phase, Long durationMs, Boolean failed, String subagentId, String goal, String model,
        Long inputTokens, Long outputTokens, Boolean alreadyStreamed, Integer streamedPrefixLength, String interimId,
        DelegationLine delegation, List<DelegationLine> deliveredResults, SteerView steer, NativeResultView nativeResult,
        ConnectorToolName connector, RoomNoticeLink notice) {
        this(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId,
            delegation, deliveredResults, steer, nativeResult, connector, notice, null);
    }


    public ChatEvent(String type, String text, String toolName, String detail, UUID conversationId,
        Long messageId, Long executionId, String code, String message,
        String phase, Long durationMs, Boolean failed, String subagentId, String goal, String model,
        Long inputTokens, Long outputTokens, Boolean alreadyStreamed, Integer streamedPrefixLength, String interimId,
        DelegationLine delegation, List<DelegationLine> deliveredResults, SteerView steer, NativeResultView nativeResult) {
        this(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId,
            delegation, deliveredResults, steer, nativeResult, null, null);
    }


    public ChatEvent(String type, String text, String toolName, String detail, UUID conversationId,
        Long messageId, Long executionId, String code, String message,
        String phase, Long durationMs, Boolean failed, String subagentId, String goal, String model,
        Long inputTokens, Long outputTokens, Boolean alreadyStreamed, Integer streamedPrefixLength, String interimId,
        DelegationLine delegation, List<DelegationLine> deliveredResults) {
        this(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId,
            delegation, deliveredResults, null, null);
    }


    public ChatEvent(String type, String text, String toolName, String detail, UUID conversationId,
        Long messageId, Long executionId, String code, String message,
        String phase, Long durationMs, Boolean failed, String subagentId, String goal, String model,
        Long inputTokens, Long outputTokens) {
        this(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs, failed, subagentId, goal, model, inputTokens, outputTokens, null, null, null, null, null);
    }


    /** 저장하지 않는 중간 안내와 확인된 직전 delta 구간의 UTF-16 길이다. */
    public static ChatEvent interim(String text, Boolean alreadyStreamed, int streamedPrefixLength, String interimId) {
        return new ChatEvent("interim", text, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, alreadyStreamed, streamedPrefixLength, interimId, null, null);
    }


    public static final String STARTED = "started";
    public static final String COMPLETED = "completed";
    /** Control Plane 이 막아 실행하지 않은 도구 완료 사건의 {@code code} 다. */
    public static final String BLOCKED = "blocked";


    public static ChatEvent delta(String text) {
        return new ChatEvent(
            "delta", text, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null);
    }


    /**
     * 이 turn 의 루트 실행 줄이 만들어졌다.
     *
     * @param continuesMessageId 로그인을 마치고 이어 가는 turn 이면 이어 간 답의 번호. 다른 turn 은 null
     */
    public static ChatEvent started(UUID conversationId, Long executionId, Long continuesMessageId) {
        return new ChatEvent("started", null, null, null, conversationId, null, executionId, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            continuesMessageId);
    }


    /** 이 {@code started} 사건에 적용한 스킬 이름을 더한 새 사건이다. */
    public ChatEvent withAppliedSkill(String name) {
        return new ChatEvent(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId, delegation,
            deliveredResults, steer, nativeResult, connector, notice, parts, continuesMessageId, goneAttachmentIds, detailKind,
            detailConversationId, shownDetail, name, detailConversationTitle);
    }


    public static ChatEvent tool(String toolName, String detail, String phase, Long durationMs, Boolean failed) {
        return tool(toolName, detail, phase, durationMs, failed, null, false);
    }


    /** 플러그인 도구면 {@code connector} 에 서비스 이름과 도구 제목을 넣는다. 막힌 호출의 완료 사건은 {@code code} 가 {@link #BLOCKED} 다. */
    public static ChatEvent tool(String toolName, String detail, String phase, Long durationMs, Boolean failed,
        ConnectorToolName connector, boolean blocked) {
        return new ChatEvent("tool", null, toolName, detail, null, null, null, blocked ? BLOCKED : null, null, phase, durationMs, failed,
            null, null, null, null, null, null, null, null, null, null, null, null, connector, null);
    }


    /** 이 {@code tool} 사건에 기다리는 까닭과 화면을 붙잡은 대화를 더한 새 사건이다. 까닭이 없으면 그대로다. */
    public ChatEvent withDetailKind(String detailKind, UUID detailConversationId, String title) {
        if (detailKind == null) {
            return this;
        }
        return new ChatEvent(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId, delegation,
            deliveredResults, steer, nativeResult, connector, notice, parts, continuesMessageId, goneAttachmentIds, detailKind,
            detailConversationId, shownDetail, appliedSkillName,
            detailConversationId == null ? null : title);
    }


    /**
     * 이 사건을 보는 사람에게 맞춰 돌려준다.
     *
     * <p>{@code tool} 사건의 {@code detail} 은 {@link ToolDetailPolicy} 가 허락할 때만 싣고, 작업 과정
     * 줄에 보일 덧붙임은 {@code shownDetail} 에 채운다. 근거는 ADR-038 에 있다.
     *
     * <p>{@link InternalValuePolicy} 가 허락하지 않는 사람에게는 {@code subagent} 사건의 모델과 토큰을 비우고,
     * {@code switched} 사건은 보내지 않는다. 보내지 않는 사건은 빈 값으로 돌려준다.
     *
     * <p>그 밖에는 이 사건을 그대로 돌려준다.
     */
    public Optional<ChatEvent> forViewer(CurrentUser viewer) {
        if ("tool".equals(type) || "delegation_activity".equals(type)) {
            boolean completed = COMPLETED.equals(phase);
            return Optional.of(redacted(ToolDetailPolicy.detailFor(viewer, toolName, detail, completed), model, inputTokens, outputTokens,
                ToolDetailPolicy.shown(toolName, detail, completed)));
        }
        if (InternalValuePolicy.visibleTo(viewer)) {
            return Optional.of(this);
        }
        if ("switched".equals(type)) {
            return Optional.empty();
        }
        if ("subagent".equals(type)) {
            return Optional.of(redacted(detail, null, null, null, shownDetail));
        }
        return Optional.of(this);
    }


    /** 보는 사람에 따라 빼는 칸만 바꾼 새 사건이다. 나머지 칸은 그대로 옮긴다. */
    private ChatEvent redacted(String detail, String model, Long inputTokens, Long outputTokens, String shownDetail) {
        return new ChatEvent(type, text, toolName, detail, conversationId, messageId, executionId, code, message, phase, durationMs,
            failed, subagentId, goal, model, inputTokens, outputTokens, alreadyStreamed, streamedPrefixLength, interimId, delegation,
            deliveredResults, steer, nativeResult, connector, notice, parts, continuesMessageId, goneAttachmentIds, detailKind,
            detailConversationId, shownDetail, appliedSkillName, detailConversationTitle);
    }


    public static ChatEvent subagent(
        String subagentId,
        String goal,
        String model,
        String phase,
        Long inputTokens,
        Long outputTokens,
        Long durationMs,
        Boolean failed) {
        return new ChatEvent(
            "subagent",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            phase,
            durationMs,
            failed,
            subagentId,
            goal,
            model,
            inputTokens,
            outputTokens);
    }


    /**
     * 앞 provider 가 막혀 다음 모델로 넘어갔다.
     *
     * <p>{@code text} 에 넘어간 곳의 provider 와 모델을 적는다. 막힌 쪽의 오류 글은 싣지 않는다.
     */
    public static ChatEvent switched(String label) {
        return new ChatEvent(
            "switched", label, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }


    /**
     * 지금까지 흘린 답 조각을 화면에서 지우라고 알린다.
     *
     * <p>실패한 시도의 조각이 화면에 남으면 읽는 사람이 그것을 답으로 읽는다.
     */
    public static ChatEvent reset() {
        return new ChatEvent("reset", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }


    /** 저장을 마친 turn 의 종료 사건이다. 중지한 turn 은 {@code stopped}, 그 밖은 {@code done} 이다. */
    public static ChatEvent ended(ChatTurn turn) {
        return turn.cancelled()
            ? stopped(turn.conversationPublicId(), turn.messageId(), turn.executionId())
            : done(turn.conversationPublicId(), turn.messageId(), turn.executionId());
    }


    public static ChatEvent done(UUID conversationId, Long messageId, Long executionId) {
        return new ChatEvent(
            "done",
            null,
            null,
            null,
            conversationId,
            messageId,
            executionId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    }


    public static ChatEvent stopped(UUID conversationId, Long messageId, Long executionId) {
        return new ChatEvent(
            "stopped",
            null,
            null,
            null,
            conversationId,
            messageId,
            executionId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    }


    /**
     * 대화에 알림 줄이 저장됐다. 위임 결과가 도착했거나 자동 turn 한도에 닿았을 때 낸다.
     *
     * @param messageId 저장된 {@code SYSTEM} 메시지의 번호
     * @param content 알림 줄의 글
     */
    public static ChatEvent system(UUID conversationId, Long messageId, String content) {
        return system(conversationId, messageId, content, null, null);
    }


    /**
     * 위임 결과 알림 줄이 저장됐다. 화면이 이력을 다시 읽기 전에도 결과 도착 줄을 이름표로 그리도록 그 줄이 전한 결과를 싣는다.
     *
     * @param deliveredResults 그 줄이 전한 결과. 위임 결과 알림 줄이 아니면 null
     * @param nativeResult Hermes 내장 위임 결과 알림 줄이면 그 상태. 아니면 null
     */
    public static ChatEvent system(
        UUID conversationId,
        Long messageId,
        String content,
        List<DelegationLine> deliveredResults,
        NativeResultView nativeResult) {
        return new ChatEvent(
            "system",
            content,
            null,
            null,
            conversationId,
            messageId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            deliveredResults,
            null,
            nativeResult);
    }


    /**
     * 대화의 turn 이 바로 맡긴 위임이 시작했거나 끝났다(docs/features/agent/agent-team/design.md 의 「PR2 협업 보이기」). 대화 단위
     * SSE 로만 간다. 화면은 {@code delegation.parentExecutionId} 의 답 아래 줄을 이 값으로 바꾼다. {@code executionId} 칸에는
     * 위임 실행 번호를 싣는다.
     */
    public static ChatEvent delegation(UUID conversationId, DelegationLine delegation) {
        return new ChatEvent(
            "delegation",
            null,
            null,
            null,
            conversationId,
            null,
            delegation.executionId(),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            delegation,
            null);
    }


    /**
     * 그 대화의 승인 줄이 생겼거나 상태가 바뀌었다(ADR-050). 화면은 이 사건을 받으면 승인 줄을 다시 읽는다.
     *
     * <p>승인 줄의 내용은 싣지 않는다. 승인 카드는 주인만 읽는 조회 응답으로만 그린다.
     *
     * @param actionId 승인 요청 번호. {@code detail} 칸에 글로 싣는다
     */
    public static ChatEvent approval(UUID conversationId, UUID actionId) {
        return new ChatEvent("approval", null, null, actionId.toString(), conversationId, null, null, null, null, null,
            null, null, null, null, null, null, null);
    }


    /**
     * 대기 메시지를 합쳐 사용자 메시지로 저장했다. 요청한 연결이 없는 turn 이라 화면이 이 사건으로 그 글을 그린다.
     *
     * @param messageId 저장된 {@code USER} 메시지의 번호
     * @param content 합친 글
     * @param parts 합친 글의 글마다 경계. 없으면 null
     */
    public static ChatEvent user(UUID conversationId, Long messageId, String content, SentParts parts) {
        return new ChatEvent("user", content, null, null, conversationId, messageId, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            parts == null ? null : parts.parts());
    }


    /** 대기 줄이 아닌 곳에서 저장한 사용자 메시지다. 글마다의 경계가 없다. */
    public static ChatEvent user(UUID conversationId, Long messageId, String content) {
        return user(conversationId, messageId, content, null);
    }


    /**
     * steer 말풍선이 생겼거나 상태가 바뀌었다. 화면이 그 번호의 말풍선을 넣거나 상태를 바꾼다(ADR-20261116 / run-steer).
     *
     * @param messageId 말풍선 메시지의 번호
     * @param executionId 끼워 넣은 turn 의 루트 실행. 화면이 그 답 바로 위에 말풍선을 놓는다
     */
    public static ChatEvent steer(UUID conversationId, Long messageId, String text, Long executionId, SteerView steer) {
        return new ChatEvent(
            "steer", text, null, null, conversationId, messageId, executionId, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, steer, null);
    }


    /** 대기 줄이 바뀌었다. 화면이 대기 줄을 다시 읽는다. */
    public static ChatEvent pending(UUID conversationId) {
        return new ChatEvent(
            "pending", null, null, null, conversationId, null, null, null, null, null, null, null, null, null, null, null, null);
    }


    /**
     * 비서가 만든 그림을 대화 폴더에 저장했다. 화면이 답이 끝나기 전에 그 그림을 흐르는 답에 그린다(generated-image 설계의 PR7).
     *
     * @param path 결과물 폴더 안의 그림 경로. {@code detail} 칸에 넣는다
     */
    public static ChatEvent image(UUID conversationId, String path) {
        return new ChatEvent(
            "image", null, null, path, conversationId, null, null, null, null, null, null, null, null, null, null, null, null);
    }


    public static ChatEvent error(String code, String message) {
        return error(code, message, null);
    }


    /** {@code goneAttachmentIds} 는 하루 정리로 지운 첨부를 보내려 한 거절에만 있다. */
    public static ChatEvent error(String code, String message, List<Long> goneAttachmentIds) {
        return new ChatEvent("error", null, null, null, null, null, null, code, message, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, goneAttachmentIds, null, null, null, null);
    }
}
