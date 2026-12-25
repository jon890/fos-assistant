package com.bifos.assistant.usage.summary.presentation;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.skill.usage.application.dto.UserSkillUsage;
import com.bifos.assistant.usage.summary.application.dto.MonthlyUsageSummary;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사용량 화면이 받는 모양이다.
 *
 * <p>컨트롤러는 경로와 권한만 맡고 화면에 나가는 모양은 여기 둔다. 같은 저장소의 {@code ChatDtos} 와
 * {@code MemoryDtos} 가 같은 규칙을 따른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UsageDtos {

    /** 실행 기록 한 쪽. 다음 쪽이 없으면 {@code nextCursor} 는 null 이다. */
    public record ExecutionPageView(List<ExecutionView> items, String nextCursor) {
        public ExecutionPageView {
            items = List.copyOf(items);
        }
    }

    /**
     * 한 달치 환산액과 실제 청구액.
     *
     * <p>두 금액은 native 자식의 금액을 포함한다. 자식은 실행 수에 세지 않고 아래 네 칸으로 따로 센다.
     * {@code pendingSubagents}, {@code unconfirmedSubagents}, {@code unpricedSubagents} 가운데 하나라도 0 이
     * 아니면 합계가 실제보다 작다(ADR-062).
     *
     * @param month {@code 2026-09} 형태의 대상 달
     * @param estimatedCostMicros 환산 금액의 합. 금액이 있는 native 자식을 포함한다
     * @param unpricedExecutions 가격을 찾지 못해 합계에 들어가지 못한 실행 수. 금액을 확정하기 전인 실행은 세지 않는다
     * @param actualCostMicros 실제 청구액의 합. 구독 경로에서는 종량 경로였다면 낼 금액이 청구되지 않는다.
     * 금액이 있는 native 자식을 포함한다
     * @param subscriptionExecutions 구독 경로로 돈 실행 수
     * @param pricedSubagents 금액이 합계에 든 native 자식 수
     * @param pendingSubagents 사용량을 아직 확인하는 중인 native 자식 수
     * @param unconfirmedSubagents 사용량을 끝내 확인하지 못한 native 자식 수
     * @param unpricedSubagents 사용량은 적었지만 금액을 내지 못한 native 자식 수
     * @param totalExecutions 그 달 실행 건수. 가격을 찾은 것과 찾지 못한 것에 금액을 확정하기 전인 것까지 더하고 모두에게 싣는다
     */
    public record MonthlyCostView(
        String month,
        String currency,
        Long estimatedCostMicros,
        Long pricedExecutions,
        Long unpricedExecutions,
        Long actualCostMicros,
        Long subscriptionExecutions,
        Long pricedSubagents,
        Long pendingSubagents,
        Long unconfirmedSubagents,
        Long unpricedSubagents,
        Long observationIncompleteExecutions,
        long totalExecutions) {

        /**
         * 한 달치 합계를 보는 사람에 맞춰 옮긴다.
         *
         * <p>{@code internal} 이 거짓이면 통화와 금액과 건수 구분, native 자식 수를 비우고 달과 실행 건수만 싣는다.
         */
        static MonthlyCostView from(String month, MonthlyUsageSummary cost, boolean internal) {
            long total = cost.totalExecutions();
            if (!internal) {
                return new MonthlyCostView(
                    month, null, null, null, null, null, null, null, null, null, null, null, total);
            }
            return new MonthlyCostView(
                month,
                "USD",
                cost.estimatedMicros(),
                cost.pricedExecutions(),
                cost.unpricedExecutions(),
                cost.actualMicros(),
                cost.subscriptionExecutions(),
                cost.pricedSubagents(),
                cost.pendingSubagents(),
                cost.unconfirmedSubagents(),
                cost.unpricedSubagents(),
                cost.observationIncompleteExecutions(),
                total);
        }
    }

    /**
     * 로그인한 사용자 자신이 부른 스킬의 합계 한 줄이다.
     *
     * @param agentCode 에이전트 코드. 내부 값을 받지 않는 요청자에게는 null
     * @param lastConversationId 마지막 호출이 속한 대화의 공개 식별자. 그 대화를 지웠으면 null
     */
    public record MySkillUsageView(
        String agentCode,
        String agentName,
        String skillName,
        long count,
        Instant lastInvokedAt,
        UUID lastConversationId) {

        static MySkillUsageView from(UserSkillUsage usage, boolean internal) {
            return new MySkillUsageView(
                internal ? usage.agentCode() : null,
                usage.agentName(),
                usage.skillName(),
                usage.count(),
                usage.lastInvokedAt(),
                usage.lastConversationId());
        }
    }

    /**
     * 사용량 목록의 한 줄.
     *
     * @param conversationId 이 실행이 속한 대화의 공개 식별자. 대화 없이 돈 실행이면 null
     * @param hasChildren 이 실행이 부른 실행이 있는가. 화면이 트리로 들어갈 곳을 고를 때 쓴다
     * @param retryOfExecutionId 막혀서 넘어오며 이 실행이 대신한 직전 실행. 첫 시도면 null
     * @param skillNames 이 실행에서 쓴 스킬 이름. 없으면 빈 목록
     * @param providerLabel provider 가 개인 구독 선언의 것이면 선언의 이름. 아니면 null 이고 화면이 provider 로 이름을 정한다
     */
    public record ExecutionView(
        Long id,
        UUID conversationId,
        String agentCode,
        String agentName,
        String provider,
        String providerLabel,
        String model,
        String reasoningEffort,
        String costMode,
        String status,
        String errorCode,
        Long inputTokens,
        Long cachedInputTokens,
        Long outputTokens,
        Long totalTokens,
        Long latencyMs,
        Long contextChars,
        Integer contextOmittedItems,
        String runtimeFingerprint,
        String instructionsHash,
        Long estimatedCostMicros,
        Long actualCostMicros,
        String costCurrency,
        String pricingVersion,
        Instant startedAt,
        boolean hasChildren,
        Long retryOfExecutionId,
        List<String> skillNames) {

        /**
         * 자식 여부와 스킬 이름을 받아서만 만든다.
         *
         * <p>{@code hasChildren} 을 거짓으로 채워 주는 짧은 형태를 두지 않는다. 그것을 부르면 자식이
         * 있는 실행이 목록에 표시 없이 보이고, 컴파일은 통과한다. 부르는 쪽이 자식을 셀지 정하게 한다.
         *
         * <p>{@code agent} 는 행이 없으면 null 이다. 그 줄은 에이전트 코드와 이름만 비운다.
         *
         * <p>{@code internal} 이 거짓이면 에이전트 코드, 모델, 토큰, 금액, 문맥 크기, 설정 구분값을 비운다.
         * 오류 코드와 걸린 시간과 스킬 이름은 그대로 싣는다.
         */
        static ExecutionView from(
            AgentExecution execution,
            Agent agent,
            UUID conversationPublicId,
            boolean hasChildren,
            List<String> skillNames,
            String providerLabel,
            boolean internal) {
            return new ExecutionView(
                execution.id(),
                conversationPublicId,
                !internal || agent == null ? null : agent.code(),
                agent == null ? null : agent.name(),
                internal ? execution.provider() : null,
                internal ? providerLabel : null,
                internal ? execution.model() : null,
                internal ? execution.reasoningEffort() : null,
                internal ? execution.costMode().name() : null,
                execution.status().name(),
                execution.errorCode(),
                internal ? execution.inputTokens() : null,
                internal ? execution.cachedInputTokens() : null,
                internal ? execution.outputTokens() : null,
                internal ? execution.totalTokens() : null,
                execution.latencyMs(),
                internal ? execution.contextChars() : null,
                internal ? execution.contextOmittedItems() : null,
                internal ? execution.runtimeFingerprint() : null,
                internal ? execution.instructionsHash() : null,
                internal ? execution.estimatedCostMicros() : null,
                internal ? execution.actualCostMicros() : null,
                internal ? execution.costCurrency() : null,
                internal ? execution.pricingVersion() : null,
                execution.startedAt(),
                hasChildren,
                execution.retryOfExecutionId(),
                skillNames);
        }
    }
}
