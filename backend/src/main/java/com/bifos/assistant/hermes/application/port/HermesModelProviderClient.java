package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.shared.error.ApiException;
import java.util.List;

/** 대시보드 plugin 의 provider 선언 목록({@code GET /api/model-providers})을 읽는다. */
public interface HermesModelProviderClient {

    /**
     * 선언 목록이다. 모양이 맞지 않는 항목은 빼고 낸다.
     *
     * @throws ApiException {@code HERMES_UNAVAILABLE}. 부르지 못했거나 답의 모양이 틀렸을 때
     */
    List<ModelProviderDeclaration> listProviders();
}
