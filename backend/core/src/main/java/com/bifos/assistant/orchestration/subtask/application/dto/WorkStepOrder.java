package com.bifos.assistant.orchestration.subtask.application.dto;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 비서가 넘긴 단계 목록의 모양 검사와 {@code after} 를 따른 순서다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」). 맡기기와 계획
 * 만들기(docs/features/agent/plan-preview/design.md 의 「계획 만들기」)가 같은 검사를 쓴다.
 *
 * @param order 앞 단계가 먼저 오는 받은 목록의 위치. 같은 단계 안에서는 받은 순서를 지킨다. 어겼으면 비어 있다
 * @param problem 고칠 방법을 담은 한국어 한 줄. 어기지 않았으면 null
 */
public record WorkStepOrder(List<Integer> order, String problem) {

    /** 줄 이름의 길이 상한이다. */
    public static final int NAME_MAX_CHARS = 60;
    /** 지시의 길이 상한이다. 대화 메시지 상한과 같다. */
    public static final int TASK_MAX_CHARS = 8000;
    private static final String CYCLE = "after 가 서로를 가리켜 순서를 정할 수 없다. 순환을 없애고 다시 부른다";


    public WorkStepOrder {
        order = List.copyOf(order);
    }


    /**
     * 이름, 에이전트, 지시가 비지 않았고 길이 안인지 본 뒤 순서를 정한다.
     *
     * @param agentRequired 단계마다 {@code agent_code} 가 있어야 하는가. 계획은 비우면 계획을 만든 turn 의 에이전트라 거짓이다
     */
    public static WorkStepOrder of(List<WorkStep> steps, boolean agentRequired) {
        for (WorkStep step : steps) {
            if (blank(step.name()) || agentRequired && blank(step.agentCode()) || blank(step.task())) {
                return refused(agentRequired ? "steps 마다 name, agent_code, task 를 비우지 않고 넣는다" : "steps 마다 name, task 를 비우지 않고 넣는다");
            }
            if (length(step.name().strip()) > NAME_MAX_CHARS || length(step.task()) > TASK_MAX_CHARS) {
                return refused("name 은 " + NAME_MAX_CHARS + "자, task 는 " + TASK_MAX_CHARS + "자까지다. 줄여 다시 부른다");
            }
        }
        return orderOf(steps);
    }


    /** 같은 요청의 {@code after} 를 따라 앞 하위 작업이 먼저 오는 순서다. */
    private static WorkStepOrder orderOf(List<WorkStep> steps) {
        if (steps.isEmpty()) {
            return refused("steps 에 하위 작업을 하나 이상 넣는다");
        }
        Map<String, Integer> indexOf = new HashMap<>();
        for (int index = 0; index < steps.size(); index++) {
            String key = steps.get(index).key();
            if (key == null || key.isBlank() || indexOf.putIfAbsent(key, index) != null) {
                return refused("steps 의 key 는 비어 있지 않고 서로 달라야 한다: " + key);
            }
        }
        for (WorkStep step : steps) {
            for (String after : step.afterKeys()) {
                if (!indexOf.containsKey(after) || after.equals(step.key())) {
                    return refused("after 의 " + after + " 는 같은 요청의 다른 key 가 아니다. 앞 하위 작업의 key 를 넣는다");
                }
            }
        }
        List<Integer> order = new ArrayList<>();
        Set<Integer> placed = new HashSet<>();
        while (order.size() < steps.size()) {
            boolean progressed = false;
            for (int index = 0; index < steps.size(); index++) {
                if (!placed.contains(index) && steps.get(index).afterKeys().stream().map(indexOf::get).allMatch(placed::contains)) {
                    order.add(index);
                    placed.add(index);
                    progressed = true;
                }
            }
            if (!progressed) {
                return refused(CYCLE);
            }
        }
        return new WorkStepOrder(order, null);
    }


    /**
     * 저장할 줄 목록의 {@code after} 가 자기보다 앞 순번만 가리키는지 본다.
     *
     * @throws IllegalArgumentException 줄이 없거나, 자기 순번 이상을 가리키는 {@code after} 가 있다
     */
    public static void requireOrdered(List<NewSubtask> steps) {
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("a work needs at least one subtask");
        }
        for (int seq = 0; seq < steps.size(); seq++) {
            for (int index : steps.get(seq).after()) {
                if (index < 0 || index >= seq) {
                    throw new IllegalArgumentException("after must point to an earlier step: " + index);
                }
            }
        }
    }


    /** 글이 비었거나 공백뿐인가. */
    public static boolean blank(String text) {
        return text == null || text.isBlank();
    }


    /** 글자 수다. 한글 한 자를 한 자로 센다. */
    public static int length(String text) {
        return text.codePointCount(0, text.length());
    }


    private static WorkStepOrder refused(String problem) {
        return new WorkStepOrder(List.of(), problem);
    }
}
