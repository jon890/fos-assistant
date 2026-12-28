package com.bifos.assistant.hermes.application.dto;

import java.util.List;
import java.util.Locale;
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
 * @param catalog 모델 목록을 읽은 결과와 모델 이름의 규칙. 이 칸을 내지 않는 옛 대시보드 plugin 의 선언이면 null 이다
 * @param appearance 우리가 만든 회사 표식. 선언에 없으면 null 이다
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
    List<Failure> failures,
    ModelCatalog catalog,
    Appearance appearance) {


    /** 원문의 {@code {resetAt}} 자리다. Control Plane 이 재설정 시각으로 바꾼다. */
    public static final String RESET_AT = "resetAt";

    /** 앞머리를 뗀 모델 id 의 모양이다. 계열 이름, 버전 숫자, 있으면 여덟 자리 날짜다. */
    private static final Pattern VERSIONED_NAME = Pattern.compile("([a-z]+)-(\\d{1,7}(?:-\\d{1,7})*)(?:-\\d{8})?");

    public ModelProviderDeclaration {
        models = List.copyOf(models);
        tokenReaders = List.copyOf(tokenReaders);
        failures = List.copyOf(failures);
    }


    /** 표식이 없는 선언이다. */
    public ModelProviderDeclaration(
        String id,
        String categoryName,
        String providerLabel,
        String hermesProvider,
        List<Model> models,
        List<String> tokenReaders,
        boolean installable,
        Credential credential,
        Pricing pricing,
        List<Failure> failures,
        ModelCatalog catalog) {
        this(id, categoryName, providerLabel, hermesProvider, models, tokenReaders, installable, credential, pricing, failures, catalog, null);
    }


    /** 모델 목록 칸이 없는 선언이다. */
    public ModelProviderDeclaration(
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
        this(id, categoryName, providerLabel, hermesProvider, models, tokenReaders, installable, credential, pricing, failures, null);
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


    /** @param efforts 그 모델이 받는 강도. 낮은 것부터다. 비었으면 강도를 받지 않는 모델이다 */
    public record Model(String id, String label, List<String> efforts) {

        public Model {
            efforts = List.copyOf(efforts);
        }
    }

    /**
     * 모델 목록을 읽은 결과와 모델 이름의 규칙이다(새 Claude 모델 고르기 설계 「API 계약」).
     *
     * @param read 이번에 목록을 읽었는가. 거짓이면 {@code models} 는 마지막으로 읽은 목록이거나 비었다
     * @param runtimeVersion 목록을 읽은 실행 프로그램의 버전. 모르면 null
     * @param idPattern 관리자가 추가하는 모델 이름의 정규식. null 이면 추가할 수 없다. Java 정규식으로 읽히지 않으면 만들 수 없다
     * @param namePrefix 모델 id 에서 떼고 보일 앞머리. null 이면 id 로 이름을 만들지 않는다
     * @param omitted 목록에서 뺀 모델과 까닭
     */
    public record ModelCatalog(
        boolean read, String runtimeVersion, String idPattern, String namePrefix, List<OmittedModel> omitted) {

        public ModelCatalog {
            omitted = List.copyOf(omitted);
            if (idPattern != null) {
                Pattern.compile(idPattern);
            }
        }


        /** 뺀 모델이 없는 목록이다. */
        public ModelCatalog(boolean read, String runtimeVersion, String idPattern, String namePrefix) {
            this(read, runtimeVersion, idPattern, namePrefix, List.of());
        }
    }

    /**
     * 회사 로고 대신 보일 표식이다. 대시보드 plugin 이 정한 색 이름과 글자만 낸다.
     *
     * @param color 화면이 가진 색 이름
     * @param letters 영문 한두 글자
     */
    public record Appearance(String color, String letters) {
    }

    /** 회사의 목록에 있지만 고를 수 있는 모델에서 뺀 모델이다. */
    public record OmittedModel(String id, ModelOmission reason) {
    }

    /** 모델을 목록에서 뺀 까닭이다(ChatGPT 와 Grok 구독 연결 설계 「사진 지원」). */
    public enum ModelOmission {
        /** 사진을 받지 않는다. */
        NO_IMAGE_INPUT,
        /** 그림이나 동영상을 만들고 글로 답하지 않는다. */
        NO_TEXT_OUTPUT,
        /** 사진 지원을 확인하지 못했다. 새로 나온 모델일 수 있어 이름으로 추가하는 것은 막지 않는다. */
        UNKNOWN
    }


    /**
     * 사용자가 넣는 토큰의 선언이다(Claude 구독 설계 「provider 선언」 의 {@code credential}).
     *
     * <p>서비스 이름이 든 안내 문구도 여기서 온다. Control Plane 과 화면은 이 글을 그대로 보이기만 한다.
     *
     * @param pattern 토큰 형식 정규식. 넣을 때 확인은 이것뿐이다. Java 정규식으로 읽히지 않으면 만들 수 없다
     * @param lifetimeDays 토큰의 수명 일수. 스스로 갱신하는 구독처럼 정해진 수명이 없으면 null 이고 만료를 보지 않는다
     * @param noticeBeforeDays 끝나기 며칠 전에 미리 알리는가. 없으면 null 이고 미리 알리지 않는다
     * @param howTo 토큰을 만드는 방법 안내. 없으면 null
     * @param notices 구독을 쓸 때 알아 둘 안내. 언제 펼치는지는 화면이 정한다
     * @param login 회사 화면에서 승인하는 로그인의 종류. null 이면 사용자가 토큰을 붙여 넣는다
     */
    public record Credential(
        String pattern, Integer lifetimeDays, Integer noticeBeforeDays, String howTo, List<String> notices, String login) {

        public Credential {
            Pattern.compile(pattern);
            notices = List.copyOf(notices);
        }


        /** 토큰을 붙여 넣는 구독이다. */
        public Credential(String pattern, Integer lifetimeDays, Integer noticeBeforeDays, String howTo, List<String> notices) {
            this(pattern, lifetimeDays, noticeBeforeDays, howTo, notices, null);
        }


        /** 단추를 눌러 회사 화면에서 승인해 연결하는 구독인가. */
        public boolean byLogin() {
            return login != null;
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
        CONNECT_FAILED,
        /** 단계에 정한 모델이 없거나, 설치된 실행 프로그램의 버전으로는 쓸 수 없다. 관리자에게 모델과 단계를 알린다. */
        MODEL_REJECTED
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


    /** 모델 목록을 이번에 읽었는가. 목록 칸을 내지 않는 옛 선언은 파일에 적힌 목록이라 읽은 것으로 본다. */
    public boolean modelsRead() {
        return catalog == null || catalog.read();
    }


    /** 목록에서 뺀 모델이다. 목록 칸을 내지 않는 선언이면 비었다. */
    public List<OmittedModel> omittedModels() {
        return catalog == null ? List.of() : catalog.omitted();
    }


    /** 그 모델을 목록에서 뺀 까닭이다. 빼지 않았거나 회사의 목록에 없는 이름이면 비어 있다. */
    public Optional<ModelOmission> omission(String modelId) {
        return omittedModels().stream().filter(model -> model.id().equals(modelId)).map(OmittedModel::reason).findFirst();
    }


    /** 관리자가 목록에 없는 모델로 추가할 수 있는 이름인가. 그 모델이 실제로 있는지는 보지 않는다. */
    public boolean acceptsModelId(String modelId) {
        return catalog != null && catalog.idPattern() != null && Pattern.compile(catalog.idPattern()).matcher(modelId).matches();
    }


    /**
     * 사용자에게 보일 모델 이름이다. id 에서 앞머리와 끝의 여덟 자리 날짜를 떼고 {@code sonnet-5-6} 을 {@code Sonnet 5.6} 으로 바꾼다.
     * 그 모양이 아니면 id 를 그대로 준다. 앞머리를 모르는 옛 선언은 목록에 적힌 이름을 쓴다.
     */
    public String modelLabel(String modelId) {
        if (modelId == null) {
            return null;
        }
        if (catalog == null || catalog.namePrefix() == null) {
            return model(modelId).map(Model::label).orElse(modelId);
        }
        if (!modelId.startsWith(catalog.namePrefix())) {
            return modelId;
        }
        Matcher name = VERSIONED_NAME.matcher(modelId.substring(catalog.namePrefix().length()));
        if (!name.matches()) {
            return modelId;
        }
        String family = name.group(1);
        return family.substring(0, 1).toUpperCase(Locale.ROOT) + family.substring(1) + " " + name.group(2).replace('-', '.');
    }
}
