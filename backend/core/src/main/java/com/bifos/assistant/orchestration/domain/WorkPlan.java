package com.bifos.assistant.orchestration.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 계획 카드의 계획 JSON 이다(docs/features/agent/plan-preview/design.md 의 「계획 저장」). 단계의 이름과 지시는 하위 작업 줄에 있고, 여기에는 줄이 아닌
 * 것(조건 질문, 대화에서 읽은 조건, 단계 한 줄 설명, 로그인 확인, 시작 때 확정한 조건)을 둔다. 같은 일의 줄마다 같은 값을 적는다.
 *
 * @param v 모양의 버전
 * @param questions 시작 전에 사용자가 고를 조건 질문. 0~3개이고 화면이 1번 단계로 그린다
 * @param known 비서가 대화에서 읽은 조건 글
 * @param steps 줄 순번({@code seq})마다 단계 한 줄 설명
 * @param loginCheck 시작하기 전에 비서가 로그인 상태를 볼지
 * @param conditions 시작할 때 확정한 조건 줄의 글. 시작 전에는 null
 * @param startedByHuman 시작 단추나 조건 보내기를 사람이 눌렀으면 참, 자동으로 시작했으면 거짓. 종전 데이터 또는 시작 전에는 null
 * @param purchasePreparation 주문서 준비 이상의 구매 단계가 있는가. 자동 시작 도입 전 저장된 계획에는 null
 */
public record WorkPlan(int v, List<Question> questions, List<String> known, List<Step> steps, boolean loginCheck, String conditions,
    boolean withUserMessage, Long loginExecutionId, Boolean startedByHuman, Boolean purchasePreparation) {


    public static final int VERSION = 1;
    /** 누르지 않은 계획을 접는 기한이다(스펙 DECISION3, DECISION21). */
    public static final Duration TTL = Duration.ofHours(24);
    public static final int MAX_QUESTIONS = 3;
    public static final int MAX_CHIPS = 6;
    public static final int MAX_CHIP = 40;
    public static final int MAX_KEY = 40;
    public static final int MAX_LABEL = 40;
    public static final int MAX_SUMMARY = 80;
    public static final int MAX_KNOWN = 6;
    public static final int MAX_KNOWN_TEXT = 100;

    public WorkPlan {
        questions = questions == null ? List.of() : List.copyOf(questions);
        known = known == null ? List.of() : List.copyOf(known);
        steps = steps == null ? List.of() : List.copyOf(steps);
    }


    /** 시작하기 전의 계획이다. */
    public static WorkPlan of(List<Question> questions, List<String> known, List<Step> steps, boolean loginCheck) {
        return new WorkPlan(VERSION, questions, known, steps, loginCheck, null, false, null, null, false);
    }


    public WorkPlan withStart(String confirmedConditions, Long executionId, Boolean human) {
        return new WorkPlan(v, questions, known, steps, loginCheck, confirmedConditions, withUserMessage, executionId, human, purchasePreparation);
    }


    public WorkPlan withOriginalMessage() {
        return new WorkPlan(v, questions, known, steps, loginCheck, conditions, true, loginExecutionId, startedByHuman, purchasePreparation);
    }


    public WorkPlan withPurchasePreparation() {
        return new WorkPlan(v, questions, known, steps, loginCheck, conditions, withUserMessage, loginExecutionId, startedByHuman, true);
    }


    /** 직접 고친 줄의 설명만 새 지시로 바꾸고 계획과 시작 때 정한 조건을 유지한다. */
    public WorkPlan withStepSummaries(Map<Integer, String> summaries) {
        List<Step> updated = new ArrayList<>(steps);
        summaries.forEach((seq, summary) -> {
            while (updated.size() <= seq) {
                updated.add(new Step(null));
            }
            updated.set(seq, new Step(summary));
        });
        return new WorkPlan(v, questions, known, updated, loginCheck, conditions, withUserMessage, loginExecutionId, startedByHuman, purchasePreparation);
    }


    /** 자동 시작이 생기기 전 저장된 계획에는 표지가 없다. 그 시기의 시작 요청은 사람이 만들었다. */
    public boolean humanStarted() {
        return !Boolean.FALSE.equals(startedByHuman);
    }


    /**
     * 시작한 이 계획이 주문서 준비를 맡긴 것인가. 구매로 표시한 계획이면 서버가 시작했어도 같다(스펙 DECISION33 의 2026-12-18 개정). 사람 대화에서 온
     * 실행인지와 결제 최종 단추를 사람이 누르는지는 부르는 쪽이 따로 본다. 표시가 없는 이전 자료는 시작 단추가 맡긴 것이다.
     */
    public boolean allowsLegacyPurchasePreparation() {
        return purchasePreparation == null ? humanStarted() : purchasePreparation;
    }


    /**
     * 저장할 수 없는 곳이다. 비서가 고쳐 다시 부르도록 칸 이름과 상한을 적는다(설계 「계획 만들기」).
     *
     * @param stepCount 하위 작업 줄 수. 단계 설명 수와 같아야 한다
     * @return 고칠 곳. 없으면 빈 목록
     */
    public List<String> problems(int stepCount) {
        List<String> found = new ArrayList<>();
        if (questions.size() > MAX_QUESTIONS) {
            found.add("questions: 0~" + MAX_QUESTIONS + "개");
        }
        Set<String> keys = new HashSet<>();
        for (Question question : questions) {
            if (blank(question.key()) || length(question.key()) > MAX_KEY || !keys.add(question.key())) {
                found.add("questions.key: 비지 않고 서로 다르며 " + MAX_KEY + "자까지");
            }
            if (blank(question.label()) || length(question.label()) > MAX_LABEL) {
                found.add("questions.label: 비지 않고 " + MAX_LABEL + "자까지");
            }
            if (question.chips().isEmpty() || question.chips().size() > MAX_CHIPS) {
                found.add("questions.chips: 1~" + MAX_CHIPS + "개");
            }
            if (question.chips().stream().anyMatch(chip -> blank(chip) || length(chip) > MAX_CHIP)) {
                found.add("questions.chips: 칩마다 비지 않고 " + MAX_CHIP + "자까지");
            }
        }
        if (known.size() > MAX_KNOWN || known.stream().anyMatch(text -> blank(text) || length(text) > MAX_KNOWN_TEXT)) {
            found.add("known: " + MAX_KNOWN + "개까지, 항목마다 비지 않고 " + MAX_KNOWN_TEXT + "자까지");
        }
        if (steps.size() != stepCount) {
            found.add("steps.summary: 단계마다 하나");
        }
        if (steps.stream().anyMatch(step -> blank(step.summary()) || length(step.summary()) > MAX_SUMMARY)) {
            found.add("steps.summary: 비지 않고 " + MAX_SUMMARY + "자까지");
        }
        return found.stream().distinct().toList();
    }


    /** 접히는 시각이다. 「시작 중」 이면 누른 때부터, 아니면 마지막으로 만들거나 고친 때부터 {@link #TTL} 뒤다(설계 「기한」). */
    public static Instant expiresAt(Instant plannedAt, Instant startRequestedAt) {
        return (startRequestedAt != null ? startRequestedAt : plannedAt).plus(TTL);
    }


    /** 기한이 지났는가. {@code now} 가 접히는 시각과 같거나 뒤면 참이다. 카드, 고치기, 훑기가 같은 경계를 쓴다. */
    public static boolean expired(Instant plannedAt, Instant startRequestedAt, Instant now) {
        return !now.isBefore(expiresAt(plannedAt, startRequestedAt));
    }


    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }


    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }


    /**
     * 조건 질문 하나다.
     *
     * @param key 같은 뜻의 질문이면 고쳐도 같은 값. 시작 요청의 고른 값과 화면의 고르던 값을 짝짓는 이름이다
     * @param label 질문 이름(예: 「예산(1박)」)
     * @param chips 고를 수 있는 값. 직접 입력은 늘 열린다
     */
    public record Question(String key, String label, List<String> chips) {

        public Question {
            chips = chips == null ? List.of() : List.copyOf(chips);
        }
    }

    /** 단계 하나의 무엇을 하는지 한 줄이다. */
    public record Step(String summary) {
    }
}
