package com.bifos.assistant.admin.quality.presentation;

import com.bifos.assistant.quality.application.dto.EvalModelPin;
import com.bifos.assistant.quality.application.dto.EvaluationUserStatus;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelChoice;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelState;
import com.bifos.assistant.quality.question.application.dto.GivenDefinition;
import com.bifos.assistant.quality.question.application.dto.PendingAction;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.List;
import tools.jackson.databind.JsonNode;
import java.util.UUID;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 품질 관리자 API 의 요청과 응답이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class QualityAdminDtos {

    /**
     * 평가 전용 사용자를 준비하는 요청이다. profile 이름 규칙은 사람 더하기와 같다.
     *
     * @param hermesProfile 운영이 실행 공간과 첨부 정책에 등록한 profile 이름. 이미 준비된 사용자가 있으면 무시한다
     */
    public record PrepareEvaluationUserRequest(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9-]{0,63}") String hermesProfile) {
    }

    /** 로컬 결과를 올리는 인증값이다. 글로 바꿀 때 값이 나가지 않게 가린다. */
    public record WriteEvalImportTokenRequest(@NotBlank String token) {

        @Override
        public String toString() {
            return "WriteEvalImportTokenRequest[token=***]";
        }
    }

    /**
     * 평가 전용 사용자의 준비 상태다.
     *
     * @param missing 빠진 것. 비었으면 준비됐다
     */
    public record EvaluationUserView(boolean ready, String hermesProfile, List<String> missing) {

        static EvaluationUserView of(EvaluationUserStatus status) {
            return new EvaluationUserView(status.ready(), status.hermesProfile(), status.missing());
        }
    }

    /**
     * 배포 뒤 확인이 돌 범주와 단계다. 정하지 않았으면 두 칸 모두 null 이고 공용 단계로 돈다.
     *
     * @param category 개인 구독 선언의 id
     * @param unreadable 저장된 값이 깨져 읽지 못한다. 다시 정하거나 비우면 고쳐진다
     */
    public record CheckModelView(String category, ModelTier tier, boolean unreadable) {

        static CheckModelView of(CheckModelState state) {
            CheckModelChoice choice = state.choice();
            return new CheckModelView(choice == null ? null : choice.category(), choice == null ? null : choice.tier(), state.unreadable());
        }
    }

    /** 배포 뒤 확인이 돌 범주와 단계를 정하는 요청이다. 그룹이 켠 범주의 채운 단계여야 한다. */
    public record ChooseCheckModelRequest(@NotBlank @Size(max = 64) String category, @NotNull ModelTier tier) {
    }

    /**
     * 평가를 시작하는 요청이다.
     *
     * @param bundles 고를 묶음 id. 비거나 없으면 전체
     * @param tier 모델 단계. 없으면 평가 사용자에게 걸리는 기본 단계다. 모르는 값이면 400
     * @param model 고정할 모델. 있으면 단계 없이 문항 대화의 모든 실행이 이 값으로 돈다. 단계와 함께 주거나 provider 나 모델이 비면 400
     */
    public record StartEvalRequest(List<String> bundles, ModelTier tier, EvalModelPin model, UUID requestId, Long expectedAdminId) {
    }

    /**
     * 관리자 본인 대화를 판정하는 요청이다.
     *
     * @param conversation 부른 사람의 대화 공개 식별자
     * @param since 저장한 로그인의 변화를 볼 기준 시각. 기대에 {@code savedLogin} 이 있을 때 필요하다
     * @param expect 묶음 파일 문항의 {@code expect} 와 같은 모양의 기대
     */
    public record SelfJudgeRequest(UUID conversation, Instant since, JsonNode expect) {
    }

    /**
     * 시나리오를 시작하는 요청이다. 시나리오 id 하나만 받고 사용자, profile, 주소, 계정은 받지 않는다.
     *
     * @param scenario 정의 파일의 id
     */
    public record StartScenarioRequest(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9-]{0,63}") String scenario) {
    }

    /**
     * 평가 묶음이나 문항을 더하는 요청이다.
     *
     * @param bundleKey 더할 묶음의 id 이거나 문항을 더할 묶음의 id
     * @param body 묶음 파일과 같은 모양의 글. 칸은 저장할 때 검사한다
     */
    public record AddEvalDefinitionRequest(@NotNull DefinitionKind kind, @NotBlank String bundleKey, @NotNull GivenDefinition body) {
    }

    /** 고친 글을 저장하는 요청이다. {@code version} 은 화면이 읽은 버전이다. */
    public record SaveEvalDefinitionRequest(@NotNull Integer version, @NotNull GivenDefinition body) {
    }

    /** 앞 버전의 글로 되돌리는 요청이다. {@code version} 은 화면이 읽은 버전이다. */
    public record RestoreEvalDefinitionRequest(@NotNull Integer version, @NotNull Integer toVersion) {
    }

    /** 기다리는 개발 PR 의 글을 받거나 버리는 요청이다. 두 번호는 화면이 읽은 것이다. */
    public record ResolvePendingEvalDefinitionRequest(@NotNull Integer version, @NotNull Integer pendingRev, @NotNull PendingAction action) {
    }
}
