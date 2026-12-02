package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.shared.util.ExternalData;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 승인한 주문서 채우기가 탭을 비서에게 넘길 때 비서에게 줄 안내다(docs/features/connectors/purchase-flow/design.md 의 「깨우기」). Control Plane
 * 이 정한 글이고 플러그인의 글을 옮기지 않는다. 승인한 상품 주소와 옵션 글은 준비 결과에서 온 외부 글이라 {@link ExternalData} 로 감싼다.
 * 자동 turn 과 이어 가기 도구의 결과가 같은 글을 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class CheckoutAgentGuide {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String LEAD = "승인한 주문서 채우기가 상품 화면의 가격을 다시 확인하고 그 탭을 넘겼다. 승인은 끝나지 않았다.";
    static final String NOT_SHEET = "승인한 주문서 채우기의 탭이 아직 주문서가 아니어서 확인하지 않았다. 승인은 끝나지 않았다.";
    static final String STEPS = "browser_page_read 와 browser_page_act 로 이 탭에서 구매하기 단추를 찾고(내려 보기, 팝업 닫기), 승인한 옵션과 수량을 고른 뒤"
        + " 바로구매로 주문서까지 간다. 이 탭의 승인한 상품 화면에서 하는 조작은 승인 카드 없이 돈다. 주문서에 닿으면 아무것도 누르지 말고 approval_resume 을"
        + " 부른다. 끝내 닿지 못하면 approval_resume 의 stuck 에 멈춘 단계를 한 줄로 적어 부른다. 사용자에게 묻기 전에 다른 판매처로 바꾸지 않는다."
        + " 처음 넘긴 때부터 30분이 지나면 이어 갈 수 없다.";


    /** 안내 글이다. 실행 원문을 읽지 못하면 승인한 값 없이 단계만 적는다. */
    static String render(String executionArgsJson, String tab, boolean notSheet) {
        List<String> lines = new ArrayList<>(List.of(notSheet ? NOT_SHEET : LEAD, "탭: " + tab));
        approved(executionArgsJson).ifPresent(lines::add);
        lines.add(STEPS);
        return String.join("\n", lines);
    }


    private static Optional<String> approved(String executionArgsJson) {
        try {
            JsonNode args = JSON.readTree(executionArgsJson);
            List<String> labels = new ArrayList<>();
            args.path("optionLabels").forEach(label -> labels.add(label.asString("")));
            String body = "승인한 상품 주소: " + args.path("url").asString("") + "\n승인한 옵션: "
                + (labels.isEmpty() ? "없음" : String.join(", ", labels)) + "\n승인한 수량: " + args.path("quantity").asInt();
            return Optional.of(ExternalData.wrap(body));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
