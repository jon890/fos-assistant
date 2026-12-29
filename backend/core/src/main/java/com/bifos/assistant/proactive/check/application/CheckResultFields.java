package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.Finding;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.Next;
import com.bifos.assistant.proactive.check.application.dto.CheckResultRead;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 결과 블록의 JSON 객체를 계약대로 검사해 {@link CheckResultBlock} 으로 바꾼다. 칸과 상한을 여기서 정한다. 답에서 블록을 찾는 일은
 * {@link CheckResultParser} 가 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class CheckResultFields {

    private static final int SUMMARY_MAX = 300;
    private static final int QUESTION_MAX = 300;
    private static final int FOLLOW_UP_MAX = 200;
    private static final int SOURCE_FAILURE_MAX = 200;
    private static final int CONNECTOR_ID_MAX = 120;
    private static final int FINDINGS_MAX = 5;
    private static final int QUESTIONS_MAX = 3;
    private static final int FOLLOW_UPS_MAX = 3;
    private static final int SOURCE_FAILURES_MAX = 5;
    private static final int REPORT_CHANGED_MAX = 3;
    private static final int REPORT_DONE_MAX = 3;
    private static final int REPORT_NEXT_MAX = 2;
    private static final int REPORT_LINE_MAX = 300;

    private static final int AREA_MAX = 40;
    private static final int TOPIC_KEY_MAX = 120;
    private static final int TITLE_MAX = 120;
    private static final int SOURCE_URL_MAX = 2000;
    private static final int WHY_IT_MATTERS_MAX = 600;
    private static final int ITEM_MAX = 300;
    private static final int ITEMS_MAX = 6;
    private static final int NEXT_TEXT_MAX = 300;
    private static final int CHANGE_SINCE_LAST_MAX = 300;
    private static final int SUGGESTIONS_MAX = 5;
    private static final int SUGGESTION_ID_MAX = 120;
    private static final int SUGGESTION_TITLE_MAX = 200;
    private static final int PROBLEMS_MAX = 3;
    private static final int PROBLEM_KEY_MAX = 120;
    private static final int PROBLEM_MAX = 300;
    private static final int RELATED_GOAL_MAX = 200;
    private static final int EVIDENCE_MAX = 5;
    private static final int EVIDENCE_KEY_MAX = 120;
    private static final int ACTION_TEXT_MAX = 200;
    private static final int EXPECTED_BENEFIT_MAX = 300;
    private static final int RISK_MAX = 200;
    /** 계약에 상한이 없는 짧은 칸(시각, next 종류)이 끝없이 길어지지 않게 하는 값이다. */
    private static final int SHORT_FIELD_MAX = 64;


    /** 읽은 JSON 객체를 계약대로 검사해 블록으로 바꾼다. */
    static CheckResultRead blockOf(JsonNode root) {
        JsonNode version = root.get("version");
        if (version == null || !version.isIntegralNumber() || version.asInt() < 1 || version.asInt() > 3) {
            return CheckResultRead.invalid(CheckInvalidReason.BAD_VERSION);
        }
        Optional<CheckOutcome> outcome = outcomeOf(root.get("outcome"));
        if (outcome.isEmpty()) {
            return CheckResultRead.invalid(CheckInvalidReason.BAD_OUTCOME);
        }
        return CheckResultRead.of(new CheckResultBlock(
            version.asInt(),
            outcome.get(),
            text(root.get("summary"), SUMMARY_MAX),
            findings(root.get("findings")),
            texts(root.get("questions"), QUESTIONS_MAX, QUESTION_MAX),
            texts(root.get("followUpCandidates"), FOLLOW_UPS_MAX, FOLLOW_UP_MAX),
            sourceFailures(root.get("sourceFailures")),
            version.asInt() >= 2 ? report(root.get("report")) : null,
            version.asInt() == 3 ? problems(root.get("problemCandidates")) : List.of(),
            suggestions(root.get("suggestions"))));
    }


    /** 모델이 내는 값은 {@code FINDINGS} 와 {@code NOTHING_NEW} 뿐이다. {@code INVALID_RESULT} 는 이 코드가 정하는 값이다. */
    private static Optional<CheckOutcome> outcomeOf(JsonNode node) {
        String value = text(node, SHORT_FIELD_MAX);
        if (CheckOutcome.FINDINGS.name().equals(value)) {
            return Optional.of(CheckOutcome.FINDINGS);
        }
        if (CheckOutcome.NOTHING_NEW.name().equals(value)) {
            return Optional.of(CheckOutcome.NOTHING_NEW);
        }
        return Optional.empty();
    }


    private static List<Finding> findings(JsonNode array) {
        List<Finding> found = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return found;
        }
        for (JsonNode element : array) {
            if (found.size() >= FINDINGS_MAX) {
                break;
            }
            if (element.isObject()) {
                found.add(finding(element));
            }
        }
        return List.copyOf(found);
    }


    private static Finding finding(JsonNode node) {
        return new Finding(
            text(node.get("area"), AREA_MAX),
            text(node.get("topicKey"), TOPIC_KEY_MAX),
            text(node.get("title"), TITLE_MAX),
            text(node.get("sourceUrl"), SOURCE_URL_MAX),
            text(node.get("checkedAt"), SHORT_FIELD_MAX),
            text(node.get("publishedAt"), SHORT_FIELD_MAX),
            text(node.get("whyItMatters"), WHY_IT_MATTERS_MAX),
            texts(node.get("facts"), ITEMS_MAX, ITEM_MAX),
            exceeds(node.get("facts"), ITEMS_MAX, ITEM_MAX),
            texts(node.get("inferences"), ITEMS_MAX, ITEM_MAX),
            texts(node.get("unknowns"), ITEMS_MAX, ITEM_MAX),
            next(node.get("next"), NEXT_TEXT_MAX),
            text(node.get("changeSinceLast"), CHANGE_SINCE_LAST_MAX));
    }


    private static Next next(JsonNode node, int textMax) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new Next(text(node.get("type"), SHORT_FIELD_MAX), text(node.get("text"), textMax));
    }


    /** 버전 3의 문제 후보를 읽는다. 객체가 아닌 원소는 건너뛰고 상한을 넘는 원소는 버린다. */
    private static List<CheckResultBlock.ProblemCandidate> problems(JsonNode array) {
        List<CheckResultBlock.ProblemCandidate> found = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return found;
        }
        for (JsonNode element : array) {
            if (found.size() >= PROBLEMS_MAX) {
                break;
            }
            if (element.isObject()) {
                found.add(problem(element));
            }
        }
        return List.copyOf(found);
    }


    /**
     * 제안 항목을 읽는다. 객체가 아닌 원소와 제목이 없는 원소는 건너뛰고 상한을 넘는 원소는 버린다. 카드 글과 시작 글은 자르지 않고
     * 옮긴다. 잘린 부탁을 보내지 않도록 길이는 저장하는 쪽이 보고 거절한다.
     */
    private static List<CheckResultBlock.Suggestion> suggestions(JsonNode array) {
        List<CheckResultBlock.Suggestion> found = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return found;
        }
        for (JsonNode element : array) {
            if (found.size() >= SUGGESTIONS_MAX) {
                break;
            }
            String title = element.isObject() ? text(element.get("title"), SUGGESTION_TITLE_MAX) : null;
            if (title == null) {
                continue;
            }
            found.add(new CheckResultBlock.Suggestion(
                text(element.get("id"), SUGGESTION_ID_MAX),
                title,
                new ProposalText(
                    text(element.get("reason"), Integer.MAX_VALUE),
                    text(element.get("source"), Integer.MAX_VALUE),
                    text(element.get("offer"), Integer.MAX_VALUE),
                    text(element.get("startText"), Integer.MAX_VALUE))));
        }
        return List.copyOf(found);
    }


    /** 읽지 못한 출처를 읽는다. 객체가 아니거나 까닭 글이 없는 원소는 건너뛰고 상한을 넘는 원소는 버린다. */
    private static List<CheckResultBlock.SourceFailure> sourceFailures(JsonNode array) {
        List<CheckResultBlock.SourceFailure> found = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return found;
        }
        for (JsonNode element : array) {
            if (found.size() >= SOURCE_FAILURES_MAX) {
                break;
            }
            String text = text(element.get("text"), SOURCE_FAILURE_MAX);
            if (text != null) {
                found.add(new CheckResultBlock.SourceFailure(text(element.get("connectorId"), CONNECTOR_ID_MAX), text));
            }
        }
        return List.copyOf(found);
    }


    private static CheckResultBlock.ProblemCandidate problem(JsonNode node) {
        return new CheckResultBlock.ProblemCandidate(
            text(node.get("problemKey"), PROBLEM_KEY_MAX),
            text(node.get("problem"), PROBLEM_MAX),
            text(node.get("relatedGoal"), RELATED_GOAL_MAX),
            texts(node.get("evidence"), EVIDENCE_MAX, EVIDENCE_KEY_MAX),
            next(node.get("proposedAction"), ACTION_TEXT_MAX),
            text(node.get("confidence"), SHORT_FIELD_MAX),
            text(node.get("expectedBenefit"), EXPECTED_BENEFIT_MAX),
            text(node.get("sideEffect"), SHORT_FIELD_MAX),
            text(node.get("risk"), RISK_MAX),
            text(node.get("changeSinceLast"), CHANGE_SINCE_LAST_MAX));
    }


    /** 모델이 쓴 승인 번호와 근거 주소는 믿지 않고 읽지 않는다. */
    private static CheckResultBlock.ReportDraft report(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new CheckResultBlock.ReportDraft(
            texts(node.get("changed"), REPORT_CHANGED_MAX, REPORT_LINE_MAX),
            texts(node.get("done"), REPORT_DONE_MAX, REPORT_LINE_MAX),
            texts(node.get("next"), REPORT_NEXT_MAX, REPORT_LINE_MAX));
    }


    /** 문자열 칸만 읽는다. 문자열이 아니거나 비어 있으면 {@code null} 이다. 앞뒤 공백은 벗기고 상한에서 자른다. */
    private static String text(JsonNode node, int max) {
        if (node == null || !node.isString()) {
            return null;
        }
        String value = node.asString().strip();
        return value.isEmpty() ? null : clip(value, max);
    }


    /** 문자열 원소만 모은다. 문자열이 아니거나 빈 원소는 건너뛰고, 상한을 넘는 원소는 버린다. */
    private static List<String> texts(JsonNode array, int maxItems, int maxLength) {
        List<String> items = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return items;
        }
        for (JsonNode element : array) {
            if (items.size() >= maxItems) {
                break;
            }
            String value = text(element, maxLength);
            if (value != null) {
                items.add(value);
            }
        }
        return List.copyOf(items);
    }


    /** {@link #texts} 가 같은 상한에서 글을 자르거나 원소를 버리는지 본다. */
    private static boolean exceeds(JsonNode array, int maxItems, int maxLength) {
        List<String> all = texts(array, Integer.MAX_VALUE, Integer.MAX_VALUE);
        return all.size() > maxItems || all.stream().anyMatch(item -> item.length() > maxLength);
    }


    /** UTF-16 대리쌍 한가운데에서 자르지 않는다. */
    private static String clip(String value, int max) {
        if (value.length() <= max) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }
}
