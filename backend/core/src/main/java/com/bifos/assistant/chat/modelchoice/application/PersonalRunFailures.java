package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.chat.modelchoice.application.dto.PinnedRunFailed;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures.UnavailableOutcome;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 개인 구독 범주로 돈 실행의 실패 글을 선언의 패턴으로 나누고, 종류에 따른 동작을 부른 뒤 대화에 보일 안내를 준다(Claude 구독 설계 「실패 분류」).
 *
 * <p>공용 범주 실행과 맞는 패턴이 없는 글은 지금 일반 실패 그대로다. 다시 시도하거나 다른 범주로 돌리지 않는다(스펙 DECISION13).
 * 범주 없이 개인 구독 provider 로 돈 실행(모델을 고정한 품질 확인)은 안내도 토큰 표시도 하지 않고 나눈 종류만 {@link PinnedRunFailed} 로 알린다.
 * 재설정 시각은 서비스 시간대로 쓴다. 사용자마다의 시간대 칸은 없다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PersonalRunFailures {

    private static final DateTimeFormatter RESET_AT = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final String RESET_AT_SLOT = "{" + ModelProviderDeclaration.RESET_AT + "}";
    /** 쓸 수 없음을 다룬 결과에 따라 선언의 안내 뒤에 붙인다. 서비스 이름이 없는 Control Plane 의 동작 결과라 선언에 두지 않는다. */
    private static final String NOTIFIED_SUFFIX = " 관리자에게 알렸어요.";
    private static final String REPAIRED_SUFFIX = " 설정을 다시 맞췄으니 한 번 더 보내 주세요.";

    private final ModelProviderDeclarations declarations;
    private final ObjectProvider<PersonalCredentialFailures> failures;
    private final ServiceTimeProperties serviceTime;
    private final ApplicationEventPublisher publisher;


    /**
     * 실패한 실행을 나눈다. 인증 실패, 쓸 수 없음, 모델 거절은 토큰 상태와 알림을 다루는 port 를 부른다. port 의 실패는 로그만 남기고 안내는 그대로 준다.
     * 쓸 수 없음의 안내는 port 가 실제로 관리자에게 알렸는지, 고쳐 썼는지에 따라 문장을 덧붙인다. 알리지 못했으면 알렸다고 쓰지 않는다.
     *
     * @param executionId 실패한 실행의 번호. 모델을 고정한 품질 확인이 자기 실행의 실패만 고를 때 쓴다
     * @return 대화에 남길 안내. 개인 구독 범주가 아니거나 맞는 패턴이 없으면 비어 있다
     */
    public Optional<String> handle(StartedModelExecution<?> started, Long agentId, Long executionId, RunResult result) {
        if (started == null || result == null) {
            return Optional.empty();
        }
        String category = started.model().category();
        if (category == null) {
            announcePinned(started, executionId, result);
            return Optional.empty();
        }
        Optional<ModelProviderDeclaration.FailureMatch> match = declarations.find(category)
            .flatMap(declaration -> declaration.classify(textOf(result)));
        if (match.isEmpty()) {
            return Optional.empty();
        }
        UnavailableOutcome outcome = act(match.get().kind(), agentId, category, started);
        return Optional.of(withoutNotifiedClaim(noticeOf(match.get())) + suffixOf(outcome));
    }


    /** 범주 없이 돈 실행의 provider 에 선언이 있으면 나눈 종류만 알린다. Hermes 의 원문은 넘기지 않는다. */
    private void announcePinned(StartedModelExecution<?> started, Long executionId, RunResult result) {
        declarations.byHermesProvider(started.model().choice().provider())
            .flatMap(declaration -> declaration.classify(textOf(result)))
            .ifPresent(match -> publisher.publishEvent(new PinnedRunFailed(executionId, match.kind())));
    }


    private UnavailableOutcome act(ModelProviderDeclaration.FailureKind kind, Long agentId, String category, StartedModelExecution<?> started) {
        PersonalCredentialFailures actions = failures.getIfAvailable();
        if (actions == null) {
            return UnavailableOutcome.NONE;
        }
        try {
            switch (kind) {
                case AUTH -> actions.authFailed(agentId, category, started.appliedRevision());
                case UNAVAILABLE -> {
                    return actions.unavailable(agentId, category);
                }
                // 안내가 관리자에게 알려 달라는 문장으로 끝나므로 알렸다는 문장을 붙이지 않는다
                case MODEL_REJECTED -> actions.modelRejected(
                    agentId, category, started.model().choice().model(), started.model().tier());
                default -> {
                    // 한도, 결제, 과부하, 원인을 가리지 못한 연결 실패는 안내만 한다
                }
            }
        } catch (RuntimeException ex) {
            // 실패 기록과 안내를 가리지 않는다. 메시지는 값을 담을 수 있어 종류만 남긴다
            log.warn("개인 구독 실패 뒤 처리를 하지 못했다 agent={} category={} kind={} error={}",
                agentId, category, kind, ex.getClass().getSimpleName());
        }
        return UnavailableOutcome.NONE;
    }


    /**
     * 옛 선언은 쓸 수 없음 안내가 이미 알렸다는 문장으로 끝난다. Control Plane 이 Hermes 묶음보다 먼저 배포되면 그 문장이 두 번 붙거나 알리지
     * 않았는데도 남으므로 떼고 결과로 다시 붙인다.
     */
    private static String withoutNotifiedClaim(String notice) {
        return notice.endsWith(NOTIFIED_SUFFIX) ? notice.substring(0, notice.length() - NOTIFIED_SUFFIX.length()) : notice;
    }


    private static String suffixOf(UnavailableOutcome outcome) {
        return switch (outcome) {
            case NOTIFIED -> NOTIFIED_SUFFIX;
            case REPAIRED -> REPAIRED_SUFFIX;
            case NONE -> "";
        };
    }


    private String noticeOf(ModelProviderDeclaration.FailureMatch match) {
        if (!match.notice().contains(RESET_AT_SLOT)) {
            return match.notice();
        }
        String when;
        try {
            when = match.resetAt() == null ? "재설정 시각" : RESET_AT.format(Instant.parse(match.resetAt()).atZone(serviceTime.zone()));
        } catch (DateTimeParseException ex) {
            when = "재설정 시각";
        }
        return match.notice().replace(RESET_AT_SLOT, when);
    }


    private static String textOf(RunResult result) {
        String output = result.output() == null ? "" : result.output();
        return result.error() == null ? output : output + "\n" + result.error();
    }
}
