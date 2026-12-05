package com.bifos.assistant.orchestration.application.dto;

import java.util.List;
import java.util.Optional;

/**
 * 비서가 {@code agent_delegate_steps} 로 넘긴 하위 작업 하나다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * @param key 같은 요청 안에서 이 하위 작업을 가리키는 이름
 * @param name 줄 이름
 * @param agentCode 맡을 에이전트
 * @param task 맡을 에이전트에게 줄 지시
 * @param afterKeys 먼저 끝나야 하는 같은 요청의 {@code key}
 * @param afterSubtasks 먼저 끝나야 하는 같은 일의 하위 작업 번호
 * @param replaces 사람이 고쳐 달라고 해 이 지시로 다시 할 같은 일의 하위 작업 번호. 새 하위 작업이면 null
 */
public record WorkStep(
    String key, String name, String agentCode, String task, List<String> afterKeys, List<Long> afterSubtasks, Long replaces) {

    public WorkStep {
        afterKeys = List.copyOf(afterKeys);
        afterSubtasks = List.copyOf(afterSubtasks);
    }


    /** 지시만 바꾼 하위 작업이다. 서버 안내를 지시 앞에 붙일 때 쓴다. */
    public WorkStep withTask(String newTask) {
        return new WorkStep(key, name, agentCode, newTask, afterKeys, afterSubtasks, replaces);
    }


    /** 이름, 에이전트, 지시가 비었거나 길이를 넘은 하위 작업이 있으면 모델에게 줄 안내다. 길이는 글자(code point) 수로 잰다. */
    public static Optional<String> textProblem(List<WorkStep> steps, int nameMax, int taskMax) {
        for (WorkStep step : steps) {
            if (blank(step.name()) || blank(step.agentCode()) || blank(step.task())) {
                return Optional.of("steps 마다 name, agent_code, task 를 비우지 않고 넣는다");
            }
            if (length(step.name().strip()) > nameMax || length(step.task()) > taskMax) {
                return Optional.of("name 은 " + nameMax + "자, task 는 " + taskMax + "자까지다. 줄여 다시 부른다");
            }
        }
        return Optional.empty();
    }


    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }


    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }


    /** 지시의 첫 줄을 줄 이름 길이로 자른다. 이름 없이 하나만 맡긴 일의 줄 이름이다. */
    public static String nameOf(String task, int maxChars) {
        String first = task.strip().lines().findFirst().orElse("").strip();
        return first.codePointCount(0, first.length()) <= maxChars
            ? first
            : first.substring(0, first.offsetByCodePoints(0, maxChars - 1)) + "…";
    }
}
