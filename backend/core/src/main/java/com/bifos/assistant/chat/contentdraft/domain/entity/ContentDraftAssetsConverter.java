package com.bifos.assistant.chat.contentdraft.domain.entity;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import java.util.List;
import tools.jackson.core.type.TypeReference;

/** revision 의 사진 참조 목록을 {@code assets_json} 문자열 칸에 왕복시킨다. 저장 오류를 침묵으로 바꾸지 않는다. */
@Converter
public class ContentDraftAssetsConverter extends JsonColumnConverter<List<ContentDraftAsset>> {

    private static final TypeReference<List<ContentDraftAsset>> TYPE = new TypeReference<>() {
    };


    @Override
    protected List<ContentDraftAsset> read(String column) {
        return List.copyOf(JSON.readValue(column, TYPE));
    }
}
