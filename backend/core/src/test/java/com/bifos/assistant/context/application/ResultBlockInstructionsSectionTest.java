package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 정리된 결과 절이 항목 이름과 주소를 어떻게 쓰라고 하는지 본다. */
class ResultBlockInstructionsSectionTest {

    private final String section = InstructionTestSupport.sets().current().body(InstructionCatalog.RESULT_BLOCK);


    @Test
    @DisplayName("항목 이름에 마크다운을 넣지 말고 주소는 href 에 http 나 https 로 두라고 한다")
    void tellsTheModelToPutUrlsInHref() {
        assertThat(section)
            .contains("이름과 note 에 마크다운을 넣지 않는다")
            .contains("항목의 href 에 http 나 https 로만 쓴다(2000자까지)")
            .contains("주소를 자르지 않고 링크 없이 이름만 보인다");
    }


    @Test
    @DisplayName("상품 후보도 결과 블록으로 두고, 확인한 대표 사진 주소만 image 에 https 로 쓰고 못 찾으면 빼라고 한다")
    void tellsTheModelToPutProductPhotosInImage() {
        assertThat(section)
            .contains("상품을 찾아 후보를 보여 주는 답도 결론 문장 뒤에 결과 블록을 두고")
            .contains("상품 항목의 image 에는 그 상품 화면이나 검색 결과에서 읽은 그 상품의 대표 사진 주소를 https 로 쓴다")
            .contains("사진 주소를 확인하지 못했으면 image 를 빼고");
    }


    @Test
    @DisplayName("상세 주소를 모르는 후보는 검색으로 찾고, 사진 주소가 없는 후보만 상품 페이지를 한 번씩 나란히 읽고, 읽지 못하면 사진 없이 답하라고 한다")
    void tellsTheModelToReadProductPagesOnceForMissingPhotos() {
        assertThat(section)
            .contains("상세 주소를 모르는 상품은 답을 쓰기 전에 가게 이름과 상품명으로 웹 검색해 그 가게의 상세 주소를 찾는다")
            .contains("사진 주소가 없는 상품은 답을 쓰기 전에 product_page_read 도구가 있으면 그 상품 상세 주소를 읽고")
            .contains("서로 다른 상품의 페이지가 똑같이 돌려준 그림은 그 상품의 사진이 아니므로 쓰지 않는다")
            .contains("보여 줄 후보만 한 번에 나란히 부르고 상품마다 한 번만 읽는다")
            .contains("다시 시도하거나 다른 판매처를 찾지 않고 image 없이 답한다");
    }


    @Test
    @DisplayName("상품 비교에 위임 결과의 주소와 값, 배송비, 단가와 묶음 수량을 함께 보이라고 한다")
    void preservesProductEvidenceInFinalAnswer() {
        assertThat(section)
            .contains("href 에 확인한 상품 상세 주소", "배송비와 단가", "위임 결과의 상품 카드에 있는 주소와 값", "묶음 수와 묶음당 개수", "총수량");
    }
}
