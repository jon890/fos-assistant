package com.bifos.assistant.followup.presentation;

import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpStarts;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.followup.domain.FollowUpDueAt;
import com.bifos.assistant.followup.presentation.FollowUpDtos.CreateFollowUpRequest;
import com.bifos.assistant.followup.presentation.FollowUpDtos.RedirectFollowUpRequest;
import com.bifos.assistant.followup.presentation.FollowUpDtos.StartFollowUpRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.common.FollowUpConfirmView;
import com.bifos.assistant.shared.contract.common.FollowUpStartView;
import com.bifos.assistant.shared.contract.common.FollowUpView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 사람이 웹에서 쓰는 할 일 경로다. 계약은 {@code docs/features/proactive/attention/flow.md} 의 「API(할 일)」 가 갖는다.
 *
 * <p>주인은 웹 토큰의 사용자다. 요청 본문으로 사용자를 받지 않는다.
 */
@RestController
@RequestMapping("/api/v1/follow-ups")
@RequiredArgsConstructor
public class FollowUpController {
    private final FollowUpService followUps;
    private final FollowUpConfirmCards confirmCards;
    private final FollowUpStarts starts;
    private final FollowUpChatStarts chatStarts;
    private final FollowUpProgress progress;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public List<FollowUpView> list() {
        CurrentUser user = currentUser.require();
        List<FollowUpSnapshot> rows = followUps.list(user);
        Map<UUID, UUID> running = progress.of(user, rows.stream().map(FollowUpSnapshot::publicId).toList());
        return rows.stream().map(row -> FollowUpDtos.from(row, running)).toList();
    }


    @PostMapping
    public FollowUpView create(@RequestBody CreateFollowUpRequest request) {
        NewFollowUp input = new NewFollowUp(
            request.title(),
            request.dueAt() == null ? null : FollowUpDueAt.parseWithOffset(request.dueAt()),
            Boolean.TRUE.equals(request.waiting()),
            request.conversationId() == null ? null : parseConversationId(request.conversationId()));
        return view(followUps.create(currentUser.require(), input));
    }


    /**
     * 본문에 있는 칸만 고친다. {@code dueAt} 은 키가 있는지와 값이 null 인지를 갈라야 해서 본문을 노드로 받는다.
     *
     * <p>{@code title} 과 {@code waiting} 은 키가 없거나 null 이면 그대로 둔다. 그 밖의 키는 읽지 않는다.
     */
    @PatchMapping("/{id}")
    public FollowUpView update(@PathVariable UUID id, @RequestBody JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("body must be a JSON object");
        }
        String title = null;
        JsonNode titleNode = body.get("title");
        if (titleNode != null && !titleNode.isNull()) {
            if (!titleNode.isString()) {
                throw invalid("title must be a string");
            }
            title = titleNode.asString();
        }
        Boolean waiting = null;
        JsonNode waitingNode = body.get("waiting");
        if (waitingNode != null && !waitingNode.isNull()) {
            if (!waitingNode.isBoolean()) {
                throw invalid("waiting must be a boolean");
            }
            waiting = waitingNode.asBoolean();
        }
        boolean dueAtPresent = body.has("dueAt");
        Instant dueAt = null;
        JsonNode dueAtNode = body.get("dueAt");
        if (dueAtNode != null && !dueAtNode.isNull()) {
            if (!dueAtNode.isString()) {
                throw invalid("dueAt must be an ISO-8601 instant with offset");
            }
            dueAt = FollowUpDueAt.parseWithOffset(dueAtNode.asString());
        }
        return view(followUps.update(currentUser.require(), id, new FollowUpPatch(title, dueAtPresent, dueAt, waiting)));
    }


    @PostMapping("/{id}/accept")
    public FollowUpView accept(@PathVariable UUID id) {
        return view(followUps.accept(currentUser.require(), id));
    }


    @PostMapping("/{id}/reject")
    public FollowUpView reject(@PathVariable UUID id) {
        return view(followUps.reject(currentUser.require(), id));
    }


    @PostMapping("/{id}/done")
    public FollowUpView done(@PathVariable UUID id) {
        return view(followUps.done(currentUser.require(), id));
    }


    /** 저장한 시작 글로 기본 대화에서 일을 시작한다. 요청은 무엇으로 보고 눌렀는지만 알리고 글을 정하지 못한다. */
    @PostMapping("/{id}/start")
    public FollowUpStartView start(@PathVariable UUID id, @RequestBody StartFollowUpRequest request) {
        if (request.proposal() == null) {
            throw invalid("proposal is required");
        }
        return FollowUpDtos.from(starts.start(currentUser.require(), id, request.proposal()));
    }


    /** 할 일의 글과 사용자가 적은 방향을 함께 기본 대화로 보낸다. */
    @PostMapping("/{id}/redirect")
    public FollowUpStartView redirect(@PathVariable UUID id, @RequestBody RedirectFollowUpRequest request) {
        if (request.proposal() == null) {
            throw invalid("proposal is required");
        }
        return FollowUpDtos.from(starts.redirect(currentUser.require(), id, request.proposal(), request.direction()));
    }


    /** 확인 카드에서 「아직이에요」 를 누른다. 할 일은 바꾸지 않는다. */
    @PostMapping("/{id}/confirms/{answerExecutionId}/keep")
    public FollowUpConfirmView keep(@PathVariable UUID id, @PathVariable long answerExecutionId) {
        return FollowUpDtos.from(confirmCards.keep(currentUser.require(), id, answerExecutionId));
    }


    /** 답이 대화에서 시작한 것으로 잘못 내린 제안을 다시 띄운다. 이미 시작한 일은 멈추지 않는다. */
    @PostMapping("/{id}/chat-starts/{answerExecutionId}/undo")
    public FollowUpView undoChatStart(@PathVariable UUID id, @PathVariable long answerExecutionId) {
        return view(chatStarts.undo(currentUser.require(), id, answerExecutionId));
    }


    /** 「하지 않기」 다. 챙기는 할 일과 받아들이지 않은 제안을 모두 닫는다. */
    @PostMapping("/{id}/drop")
    public FollowUpView drop(@PathVariable UUID id) {
        return view(followUps.drop(currentUser.require(), id));
    }


    private FollowUpView view(FollowUpSnapshot row) {
        return FollowUpDtos.from(row, progress.of(currentUser.require(), List.of(row.publicId())));
    }


    private static UUID parseConversationId(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "conversationId must be a UUID", ex);
        }
    }


    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message);
    }
}
