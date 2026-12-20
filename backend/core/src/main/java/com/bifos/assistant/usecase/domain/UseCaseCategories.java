package com.bifos.assistant.usecase.domain;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 할 일 화면 추천 탭의 범주 이름 목록이다. 화면의 범주 표({@code web/src/lib/use-cases.ts} 의 {@code USE_CASE_CATEGORIES})와 같은 순서의 같은
 * 목록이고 {@code test/repo/use-case-looks.test.ts} 가 대조한다. 선언 검사는 범주의 모양만 보고, 이 목록은 비서의 제안이 붙인 범주를 검사할 때
 * 쓴다(docs/features/agent/task-catalog/design.md 의 「템플릿 선언의 단계(PR1)」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UseCaseCategories {

    public static final List<String> IDS = List.of(
        "daily", "mail", "writing", "shopping", "travel", "life", "health", "money", "other");

    /** 범주마다 화면에 보이는 이름이다. 화면 범주 표의 {@code label} 과 같고 비서 제안의 입력이 범주의 뜻으로 쓴다. */
    public static final List<String> LABELS = List.of(
        "일상", "메일", "글쓰기", "쇼핑", "여행", "생활과 서류", "건강", "돈·투자", "그 밖");
}
