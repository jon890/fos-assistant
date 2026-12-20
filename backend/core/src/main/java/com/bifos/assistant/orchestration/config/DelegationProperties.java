package com.bifos.assistant.orchestration.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * MCP {@code agent_delegate} 로 다른 에이전트에게 맡길 때의 한도다(ADR-20261204 / agent-delegate-tools).
 *
 * @param maxDepth 새 자식이 가질 수 있는 가장 깊은 깊이. 사용자가 부른 실행이 0 이다
 * @param maxConcurrentChildren 한 루트 실행 아래에서 동시에 도는 위임 자식 수
 * @param maxActive 서버 전체에서 동시에 도는 위임 수
 * @param submitTimeout 도구가 Hermes 제출을 기다리는 시간. 넘으면 실행 번호만 돌려준다
 * @param outputMaxChars 실행 줄에 적는 답의 길이 상한. 넘으면 자르고 잘렸다는 한 줄을 붙인다
 * @param statusWaitMax {@code agent_status} 의 {@code wait_seconds} 로 기다리는 시간의 상한. 더 긴 값은 이 값으로 줄인다
 * @param delegateWaitMax 대화 turn 의 {@code agent_delegate} 가 결과를 기다리는 한 답 안의 상한. 0 이면 기다리지 않는다
 * (ADR-20261121 / delegate-wait)
 * @param cardAfter 맡긴 일이 이 시간을 넘기면 대화의 답 아래에 맡긴 일 카드가 생긴다. 답 안 기다림 상한과 따로 정한다
 * (docs/features/chat/mobile-default-chat/spec.md 의 DECISION24)
 * @param maxRunningSubtasks 한 사용자의 하위 작업이 동시에 쓰는 자리 수. 하위 작업 자신과 그 안에서 맡긴 실행을 함께 센다
 * (docs/features/agent/multi-task-card/spec.md 의 DECISION1)
 * @param stepInputMaxChars 하위 작업에 넘기는 앞 하위 작업 결과 하나의 길이 상한. 넘으면 자르고 잘렸다고 적는다
 * @param planPreview 비서가 맡기기 전에 계획 카드를 보일 수 있다. 켜면 {@code agent_delegate_steps} 의 {@code preview} 인자가 도구 정의에 들어간다
 * (docs/features/agent/plan-preview/design.md 의 DECISION8). 웹이 계획 카드를 그리기 전에는 꺼 둔다
 * @param subtaskMaxRetries 하위 작업 하나가 실패하거나 목표를 이루지 못했을 때 까닭을 받아 다시 하는 횟수의 상한. 0 이면 다시 하지 않는다
 * (docs/features/agent/multi-task-card/design.md 의 「실패한 하위 작업 다시 하기」)
 * @param maxRedelegations 실패한 줄이 있는 일의 결과를 받은 비서가 새 일로 다시 맡길 수 있는 횟수의 상한. 0 이면 다시 맡기지 못한다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.delegation")
public record DelegationProperties(
    int maxDepth,
    int maxConcurrentChildren,
    int maxActive,
    Duration submitTimeout,
    int outputMaxChars,
    @DefaultValue("20s") Duration statusWaitMax,
    @DefaultValue("2m") Duration delegateWaitMax,
    @DefaultValue("30s") Duration cardAfter,
    @DefaultValue("4") int maxRunningSubtasks,
    @DefaultValue("20000") int stepInputMaxChars,
    @DefaultValue("false") boolean planPreview,
    @DefaultValue("1") int subtaskMaxRetries,
    @DefaultValue("1") int maxRedelegations) {

    /** 값이 비었거나 0 이하이면 기동을 멈춘다. 0 이면 모든 위임이 거절되거나 답이 통째로 잘리는데 기동은 성공해 알아채지 못한다. */
    @ConstructorBinding
    public DelegationProperties {
        requirePositive("max-depth", maxDepth);
        requirePositive("max-concurrent-children", maxConcurrentChildren);
        requirePositive("max-active", maxActive);
        requirePositive("output-max-chars", outputMaxChars);
        requirePositive("submit-timeout", submitTimeout);
        requirePositive("status-wait-max", statusWaitMax);
        requireNonNegative("delegate-wait-max", delegateWaitMax);
        requirePositive("card-after", cardAfter);
        requirePositive("max-running-subtasks", maxRunningSubtasks);
        requirePositive("step-input-max-chars", stepInputMaxChars);
        requireNonNegative("subtask-max-retries", subtaskMaxRetries);
        requireNonNegative("max-redelegations", maxRedelegations);
    }


    /** 다시 하기와 다시 맡기기의 상한을 기본값(1번)으로 둔다. */
    public DelegationProperties(
        int maxDepth, int maxConcurrentChildren, int maxActive, Duration submitTimeout, int outputMaxChars, Duration statusWaitMax,
        Duration delegateWaitMax, Duration cardAfter, int maxRunningSubtasks, int stepInputMaxChars, boolean planPreview) {
        this(maxDepth, maxConcurrentChildren, maxActive, submitTimeout, outputMaxChars, statusWaitMax, delegateWaitMax, cardAfter,
            maxRunningSubtasks, stepInputMaxChars, planPreview, 1, 1);
    }


    /** 계획 카드를 끈다. 계획 카드를 보지 않는 곳과 테스트가 쓴다. */
    public DelegationProperties(
        int maxDepth, int maxConcurrentChildren, int maxActive, Duration submitTimeout, int outputMaxChars, Duration statusWaitMax,
        Duration delegateWaitMax, Duration cardAfter, int maxRunningSubtasks, int stepInputMaxChars) {
        this(maxDepth, maxConcurrentChildren, maxActive, submitTimeout, outputMaxChars, statusWaitMax, delegateWaitMax, cardAfter,
            maxRunningSubtasks, stepInputMaxChars, false);
    }


    /** 하위 작업 값을 기본값(4자리, 2만 자)으로 둔다. 하위 작업을 보지 않는 테스트가 쓴다. */
    public DelegationProperties(
        int maxDepth, int maxConcurrentChildren, int maxActive, Duration submitTimeout, int outputMaxChars,
        Duration statusWaitMax, Duration delegateWaitMax, Duration cardAfter) {
        this(maxDepth, maxConcurrentChildren, maxActive, submitTimeout, outputMaxChars, statusWaitMax, delegateWaitMax, cardAfter,
            4, 20_000);
    }


    /** 맡긴 일 카드의 기준을 기본값(30초)으로 둔다. 카드를 보지 않는 테스트가 쓴다. */
    public DelegationProperties(
        int maxDepth, int maxConcurrentChildren, int maxActive, Duration submitTimeout, int outputMaxChars,
        Duration statusWaitMax, Duration delegateWaitMax) {
        this(maxDepth, maxConcurrentChildren, maxActive, submitTimeout, outputMaxChars, statusWaitMax, delegateWaitMax,
            Duration.ofSeconds(30));
    }


    /** 0 은 기다리지 않는다는 뜻이라 받는다. 비었거나 음수면 기동을 멈춘다. */
    private static void requireNonNegative(String name, Duration value) {
        if (value == null || value.isNegative()) {
            throw new IllegalStateException("assistant.delegation." + name + " must not be negative: " + value);
        }
    }


    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException("assistant.delegation." + name + " must be positive: " + value);
        }
    }


    /** 0 은 그 동작을 끈다는 뜻이라 받는다. 음수면 기동을 멈춘다. */
    private static void requireNonNegative(String name, int value) {
        if (value < 0) {
            throw new IllegalStateException("assistant.delegation." + name + " must not be negative: " + value);
        }
    }


    private static void requirePositive(String name, int value) {
        if (value < 1) {
            throw new IllegalStateException("assistant.delegation." + name + " must be at least 1: " + value);
        }
    }
}
