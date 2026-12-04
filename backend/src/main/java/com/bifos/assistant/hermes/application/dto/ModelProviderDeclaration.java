package com.bifos.assistant.hermes.application.dto;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 대시보드 plugin 이 낸 provider 선언 하나다(Claude 구독 설계 「provider 선언」). 개인 구독 범주 하나가 된다.
 *
 * <p>Control Plane 이 쓰는 칸만 담는다.
 *
 * @param id 선언 id. 범주 id 이고 모델 설정 JSON 의 {@code personal} 키다
 * @param categoryName 화면의 범주 이름
 * @param providerLabel 실행 기록의 provider 이름
 * @param hermesProvider 실행 요청의 provider 에 넣는 Hermes provider 이름
 * @param models 관리자가 단계에 고를 수 있는 모델
 * @param tokenReaders profile 의 토큰을 읽는 다른 Hermes provider 이름
 * @param installable Hermes 에 그 provider 플러그인의 원본이 있는가
 * @param credential 사용자가 넣는 토큰의 형식과 안내. 선언에 없거나 읽지 못했으면 null 이고, 그 선언에는 토큰을 넣을 수 없다
 * @param pricing 가격표에서 찾을 이름. 선언에 없으면 null 이고 가격을 찾지 않는다
 * @param failures Hermes 실패 글의 패턴. 앞의 것부터 본다
 */
public record ModelProviderDeclaration(
    String id,
    String categoryName,
    String providerLabel,
    String hermesProvider,
    List<Model> models,
    List<String> tokenReaders,
    boolean installable,
    Credential credential,
    Pricing pricing,
    List<Failure> failures) {


    /** 원문의 {@code {resetAt}} 자리다. Control Plane 이 재설정 시각으로 바꾼다. */
    public static final String RESET_AT = "resetAt";

    public ModelProviderDeclaration {
        models = List.copyOf(models);
        tokenReaders = List.copyOf(tokenReaders);
        failures = List.copyOf(failures);
    }


    /** 가격과 실패 칸이 없는 선언이다. */
    public ModelProviderDeclaration(
        String id,
        String categoryName,
        String providerLabel,
        String hermesProvider,
        List<Model> models,
        List<String> tokenReaders,
        boolean installable,
        Credential credential) {
        this(id, categoryName, providerLabel, hermesProvider, models, tokenReaders, installable, credential, null, List.of());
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

    /**
     * 가격표에서 찾을 이름이다(Claude 구독 설계 「비용 기록」).
     *
     * @param provider 가격표의 provider 이름
     * @param stripSuffixes 모델 이름 끝에서 뗄 꼬리. 긴 맥락 표시 같은 것이다
     */
    public record Pricing(String provider, List<String> stripSuffixes) {

        public Pricing {
            stripSuffixes = List.copyOf(stripSuffixes);
        }


        /** 꼬리를 뗀 모델 이름이다. */
        public String priceModel(String model) {
            if (model == null) {
                return null;
            }
            for (String suffix : stripSuffixes) {
                if (model.endsWith(suffix)) {
                    return model.substring(0, model.length() - suffix.length());
                }
            }
            return model;
        }
    }

    /** 실패 글의 종류다. Control Plane 은 종류에 따른 동작만 갖는다(Claude 구독 설계 「실패 분류」). */
    public enum FailureKind {
        /** 구독 한도를 다 썼거나 한도 확인을 하지 못해 막았다. */
        QUOTA,
        /** 토큰이 거절됐다. */
        AUTH,
        /** 결제 문제다. */
        BILLING,
        /** 서비스가 붐빈다. */
        OVERLOAD,
        /**
         * provider 플러그인이 그 profile 에 토큰이 없다며 실행을 거절했다(로그인 격리). 설치나 토큰 반영 문제임이 확실한 신호라 다시 써 보고,
         * 고쳐지지 않으면 관리자에게 알린다.
         */
        UNAVAILABLE,
        /**
         * provider 를 부르지 못했다는 Hermes 공통 글만 왔다. 실행 파일이 없거나 플러그인이 빠졌거나 다른 로그인 문제여도 같은 글이라 원인을 가리지
         * 못한다. 다시 쓰거나 관리자에게 알리지 않고 안내만 한다.
         */
        CONNECT_FAILED
    }

    /**
     * Hermes 실패 글의 패턴 하나와 대화에 보일 안내다.
     *
     * @param pattern Java 정규식. 읽히지 않으면 만들 수 없다
     * @param notice 안내 글. {@code {resetAt}} 자리는 재설정 시각으로 바뀐다
     */
    public record Failure(FailureKind kind, String pattern, String notice) {

        public Failure {
            Pattern.compile(pattern);
        }
    }


    /**
     * 실패 글이 맞은 항목이다.
     *
     * @param resetAt 패턴의 {@code resetAt} group 이 잡은 글. 없으면 null
     */
    public record FailureMatch(FailureKind kind, String notice, String resetAt) {
    }


    /** 실패 글을 첫 번째로 맞는 항목으로 나눈다. 맞는 항목이 없으면 비어 있다. */
    public Optional<FailureMatch> classify(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        for (Failure failure : failures) {
            Pattern pattern = Pattern.compile(failure.pattern());
            Matcher matcher = pattern.matcher(text);
            if (matcher.find()) {
                String resetAt = pattern.namedGroups().containsKey(RESET_AT) ? matcher.group(RESET_AT) : null;
                return Optional.of(new FailureMatch(failure.kind(), failure.notice(), resetAt));
            }
        }
        return Optional.empty();
    }


    public Optional<Model> model(String modelId) {
        return models.stream().filter(model -> model.id().equals(modelId)).findFirst();
    }
}
