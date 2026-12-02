package com.bifos.assistant.hermes.application.dto;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 대시보드 plugin 이 낸 provider 선언 하나다(Claude 구독 설계 「provider 선언」). 개인 구독 범주 하나가 된다.
 *
 * <p>Control Plane 이 지금 쓰는 칸만 담는다. 토큰 형식과 가격, 실패 패턴은 그 칸을 쓰는 변경이 더한다.
 *
 * @param id 선언 id. 범주 id 이고 모델 설정 JSON 의 {@code personal} 키다
 * @param categoryName 화면의 범주 이름
 * @param providerLabel 실행 기록의 provider 이름
 * @param hermesProvider 실행 요청의 provider 에 넣는 Hermes provider 이름
 * @param models 관리자가 단계에 고를 수 있는 모델
 * @param tokenReaders profile 의 토큰을 읽는 다른 Hermes provider 이름
 * @param installable Hermes 에 그 provider 플러그인의 원본이 있는가
 * @param credential 사용자가 넣는 토큰의 형식과 안내. 선언에 없거나 읽지 못했으면 null 이고, 그 선언에는 토큰을 넣을 수 없다
 */
public record ModelProviderDeclaration(
    String id,
    String categoryName,
    String providerLabel,
    String hermesProvider,
    List<Model> models,
    List<String> tokenReaders,
    boolean installable,
    Credential credential) {

    public ModelProviderDeclaration {
        models = List.copyOf(models);
        tokenReaders = List.copyOf(tokenReaders);
    }


    /** 토큰 칸이 없는 선언이다. 범주와 모델만 쓰는 쪽(검사 포함)이 쓴다. */
    public ModelProviderDeclaration(
        String id,
        String categoryName,
        String providerLabel,
        String hermesProvider,
        List<Model> models,
        List<String> tokenReaders,
        boolean installable) {
        this(id, categoryName, providerLabel, hermesProvider, models, tokenReaders, installable, null);
    }


    /** @param efforts 그 모델이 받는 강도. 낮은 것부터다 */
    public record Model(String id, String label, List<String> efforts) {

        public Model {
            efforts = List.copyOf(efforts);
        }
    }

    /**
     * 사용자가 넣는 토큰의 선언이다(Claude 구독 설계 「provider 선언」 의 {@code credential}).
     *
     * <p>서비스 이름이 든 안내 문구도 여기서 온다. Control Plane 과 화면은 이 글을 그대로 보이기만 한다.
     *
     * @param pattern 토큰 형식 정규식. 넣을 때 확인은 이것뿐이다. Java 정규식으로 읽히지 않으면 만들 수 없다
     * @param lifetimeDays 토큰의 수명 일수
     * @param noticeBeforeDays 끝나기 며칠 전에 미리 알리는가
     * @param howTo 토큰을 만드는 방법 안내. 없으면 null
     * @param notices 넣기 전과 뒤에 늘 보이는 안내
     */
    public record Credential(String pattern, int lifetimeDays, int noticeBeforeDays, String howTo, List<String> notices) {

        public Credential {
            Pattern.compile(pattern);
            notices = List.copyOf(notices);
        }


        /** 값 전체가 형식에 맞는가. */
        public boolean accepts(String value) {
            return value != null && Pattern.compile(pattern).matcher(value).matches();
        }
    }


    public Optional<Model> model(String modelId) {
        return models.stream().filter(model -> model.id().equals(modelId)).findFirst();
    }
}
