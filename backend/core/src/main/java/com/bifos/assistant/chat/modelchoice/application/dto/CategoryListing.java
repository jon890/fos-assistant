package com.bifos.assistant.chat.modelchoice.application.dto;

import java.util.List;

/**
 * 한 대화의 범주 목록과 지금 도는 범주다.
 *
 * @param selected null 이면 공용 범주다
 */
public record CategoryListing(List<ModelTierOptions.Category> categories, String selected) {

    public CategoryListing {
        categories = List.copyOf(categories);
    }
}
