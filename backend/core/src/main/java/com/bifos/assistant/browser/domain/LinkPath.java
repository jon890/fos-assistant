package com.bifos.assistant.browser.domain;

import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 주소의 경로를 비서에게 줘도 되는지 본다(docs/features/browser/agent-browser/design.md 의 「링크 주소」).
 *
 * <p>막는 낱말이 있으면 막고, 뜻을 모르는 코드가 있으면 막고, 숫자만인 번호는 준다. 숫자만으로 권한이 되는 주소는 드물어 받아들인다. 여기 있는 이름은 안전 경계의 형식 목록이고 사이트를 구분하지 않는다.
 *
 * @param withheld 주소를 주지 않아야 하는가
 * @param identifies 경로만으로 상품이나 기사 하나를 가리키는가. 상품 이름 바로 뒤의 번호나 기사 번호로 끝날 때만 그렇게 본다
 */
record LinkPath(boolean withheld, boolean identifies) {

    private static final LinkPath WITHHELD = new LinkPath(true, false);
    /** 개인 화면에서 상품 번호로 보기 어려운 자릿수다. 주문 번호는 날짜를 앞에 붙여 길다. */
    private static final Pattern ORDER_LIKE = Pattern.compile("\\d{12,}");
    private static final String DATED = "20\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])";
    /** 날짜로 시작하는 긴 번호다. 주문 내역에서 눌러 들어온 화면은 앞 화면을 알 수 없어, 상품 자리에 있으면 어느 화면에서든 주문 번호로 본다. */
    private static final Pattern DATED_NUMBER = Pattern.compile("(?<!\\d)" + DATED + "[-_]?\\d{4,}");
    private static final Pattern STARTS_WITH_DATE = Pattern.compile(DATED + "\\d*");
    private static final Pattern LONG_NUMBER = Pattern.compile("\\d{6,}");
    private static final int SHORT_CODE = 15;

    /** 바로 뒤의 번호를 상품으로 볼 이름이다. */
    private static final Pattern ITEM = Pattern.compile("dp|(?:goods|products?|items?)(?:detail|view)?|prd|prod|pd|sku|catalog");
    private static final Pattern ARTICLE = Pattern.compile("articles?");
    /** 상품과 함께, 바로 뒤에 상품 낱말로 된 제목이 오는 분류의 이름이다. */
    private static final Pattern CATEGORY = Pattern.compile("categor(?:y|ies)|cate|cat|c");
    /** 짧은 공유 주소와 문서 주소의 한 글자 이름이다. 뒤에 오는 값이 권한일 수 있다. 모바일(m), 상품이나 글(p), 분류(c)는 뺀다. */
    private static final Pattern ONE_LETTER = Pattern.compile("[abd-lnoq-z]");

    /** 권한이나 개인 값이 따라오는 낱말이다. */
    private static final Pattern PRIVATE_WORD = Pattern.compile(
        "(?:order(?!ly)|guestorder|myorder|mypage|myaccount|account|acct|member|user|customer|invoice|receipt|payment|purchase|checkout|billing|refund|claim"
            + "|reserv|booking|deliver|shipment|parcel|tracking|trace|passw|pwreset|findpw|forgot|recover|reset|changep|emailver|invit|verif|confirm|activat"
            + "|login|signin|signup|unsubscrib|magic|oauth|authoriz|authent|callback|share|signed|session|token|inquir).*"
            + "|.*history|1to1|auth|sso|otp|od|ord|pw|pwd|join|email|meet");
    /** 뒤의 코드가 권한인 낱말이다. 이 이름의 호스트와 화면은 공개된 곳이 많아 경로에서만 본다. */
    private static final Pattern PRIVATE_PATH_WORD = Pattern.compile(
        "(?:gift|coupon|voucher|redeem|ticket|unsub).*|pass(?:es)?|rsvp|clicks?|qna|opt-?out|preferences?");
    /** 주문서와 결제 화면의 낱말이다. */
    private static final Pattern PAYMENT_WORD = Pattern.compile(
        "주문하기|주문서|주문확인|주문제출|결제하기|결제수단|결제확인|구매하기|"
            + "checkout|payment|(?:^|[^a-z0-9가-힣])(?:결제|"
            + "order[-_./]?(?:(?:draw[-_]?)?sheet|form|now|submit|confirm)|"
            + "(?:purchase|place|submit|confirm)[-_./]?order|pay(?:now|form|confirm)?|buy[-_]?now)(?:$|[^a-z0-9가-힣])");
    /** 본인 확인 화면의 낱말이다. */
    private static final Pattern IDENTITY_WORD = Pattern.compile("cert(?:ify|ification)?|ipin|identity");
    /** 상품과 분류의 제목에 흔해, 그 자리에서는 막지 않는 낱말이다. */
    private static final Pattern GOODS_WORD = Pattern.compile("(?:gift|coupon|voucher|ticket|order|deliver).*|pass(?:es)?");
    private static final String GOODS_KOREAN = "주문";
    private static final Pattern PRIVATE_KOREAN = Pattern.compile("주문|결제|예약|배송조회|비밀번호|초대|인증|마이페이지|문의|본인[-_\\s]*확인");

    private static final Pattern WORD_BREAK = Pattern.compile("[^A-Za-z0-9]+|(?<=[a-z0-9])(?=[A-Z])");
    private static final Pattern EXTENSION = Pattern.compile("(?i)\\.[a-z]{2,6}$");
    private static final Pattern SEPARATOR = Pattern.compile("[^\\p{L}\\d]+");
    private static final Pattern WORD = Pattern.compile("[A-Za-z]{3,}|[가-힣]{2,}");
    /** 블로그처럼 계정 이름 바로 뒤에 글의 긴 번호가 오는 두 조각 경로다. */
    private static final Pattern BLOG_NAME = Pattern.compile("[a-z\\d]+");
    private static final Pattern BLOG_POST = Pattern.compile("\\d{10,}");
    private static final Pattern MIXED = Pattern.compile("(?=.*\\d)(?=.*[A-Za-z])[A-Za-z\\d]+");
    /** 글자와 숫자가 섞여도 코드로 보지 않을 짧은 이름(v2, top10)이다. */
    private static final Pattern SHORT_NAME = Pattern.compile("[a-z]{1,6}\\d{1,2}");
    /** 글자가 조금 붙은 번호다. 통신사 이름이 앞에 붙은 기사 번호, 글자 한 자가 앞이나 뒤에 붙은 번호다. */
    private static final Pattern LETTERED_NUMBER = Pattern.compile("[A-Z]{1,6}" + DATED + "\\d{4,12}|[A-Za-z]\\d{1,20}|\\d{1,20}[A-Za-z]");
    /** 제목에 붙어 있으면 주문 번호일 수 있는 긴 번호다. */
    private static final Pattern NUMBER_IN_TITLE = Pattern.compile("\\d{4,}");

    private static final Pattern UUID = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    /** 글자 뒤에 숫자만 이어지는 상품 번호다. */
    private static final Pattern NUMBERED = Pattern.compile("[A-Za-z]{0,6}\\d{1,20}");
    private static final Pattern PRODUCT_CODE = Pattern.compile("(?=.*\\d)[A-Za-z\\d]{1," + SHORT_CODE + "}");
    private static final Pattern LONG_MIXED = Pattern.compile("(?=.*[A-Za-z])(?=.*\\d)[A-Za-z0-9]{16,}");
    private static final Pattern ALL_KINDS = Pattern.compile("(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).+");
    private static final Pattern LONG_RUN = Pattern.compile("\\d{21,}|[A-Za-z]{32,}");
    /** 소문자 사이에 대문자 묶음이 두 번 이상 끼어 있는 값이다. 사람이 지은 이름은 이렇게 쓰지 않는다. */
    private static final Pattern CAPITAL_RUNS = Pattern.compile(".*[a-z][A-Z]{2,}[a-z]+[A-Z]{2,}.*");
    private static final Pattern LETTERS = Pattern.compile("[A-Za-z]{6,}");
    /** 숫자와 글자, 소문자와 대문자가 바뀌는 자리다. 낱말 첫 글자의 대문자는 세지 않는다. */
    private static final Pattern SWITCH = Pattern.compile("(?<=\\d)(?=[A-Za-z])|(?<=[A-Za-z])(?=\\d)|(?<=[a-z])(?=[A-Z])");
    private static final int RANDOM_SWITCHES = 4;
    private static final int MIN_RANDOM = 8;
    /** 대문자로 나눈 낱말의 평균 길이가 이보다 짧으면 사람이 지은 이름으로 보지 않는다. */
    private static final double SHORT_WORD = 2.6;


    /**
     * @param segments 퍼센트 인코딩을 푼 경로 조각
     * @param personalPage 이 주소가 있던 화면이 주문 내역이나 계정 화면인가
     */
    static LinkPath of(List<String> segments, boolean personalPage) {
        List<String> names = segments.stream().filter(each -> !each.isBlank()).toList();
        boolean blog = names.size() == 2 && BLOG_NAME.matcher(withoutExtension(names.getFirst())).matches()
            && BLOG_POST.matcher(withoutExtension(names.getLast())).matches();
        String before = "";
        boolean article = false;
        boolean identifies = false;
        for (int at = 0; at < names.size(); at++) {
            String name = withoutExtension(names.get(at));
            boolean item = ITEM.matcher(before).matches();
            boolean goodsTitle = (item || CATEGORY.matcher(before).matches()) && title(name) && !NUMBER_IN_TITLE.matcher(name).find() && !code(name);
            if (blocked(name, goodsTitle) || unknownCode(name, before, item, blog) || orderLike(name, item, false, personalPage)
                || personalData(names.get(at), name, item || STARTS_WITH_DATE.matcher(name).matches())) {
                return WITHHELD;
            }
            boolean number = NUMBERED.matcher(name).matches();
            identifies = at == names.size() - 1 && ((item && (number || PRODUCT_CODE.matcher(name).matches())) || (article && number));
            before = name.toLowerCase(Locale.ROOT);
            article = ARTICLE.matcher(before).matches() || (article && number);
        }
        return new LinkPath(false, identifies);
    }


    private static String withoutExtension(String segment) {
        return EXTENSION.matcher(segment).replaceFirst("");
    }


    /** 화면이나 호스트의 이름에 개인 값이나 권한의 낱말이 있는가. */
    static boolean privateSegment(String segment) {
        return "my".equalsIgnoreCase(segment) || PRIVATE_KOREAN.matcher(segment).find() || words(segment).anyMatch(word -> PRIVATE_WORD.matcher(word).matches());
    }


    /** 주문 번호로 볼 값인가. 상품 자리의 날짜로 시작하는 긴 번호가 그렇고, 기사 번호는 뺀다. 개인 화면에서는 상품 자리의 번호도 짧을 때만 상품으로 본다. */
    static boolean orderLike(String value, boolean item, boolean news, boolean personalPage) {
        return (item && !news && DATED_NUMBER.matcher(value).find())
            || (personalPage && (ORDER_LIKE.matcher(value).find() || (!item && LONG_NUMBER.matcher(value).find())));
    }


    /** 전화번호, 이메일, 카드 번호가 들었는가. 상품 자리의 번호와 날짜로 시작하는 번호는 카드 번호의 검증 숫자와 우연히 맞을 수 있어 보지 않는다. */
    static boolean personalData(String value, boolean publicNumber) {
        return personalData(value, value, publicNumber);
    }


    /** 이메일의 {@code .com} 을 파일 확장자로 떼면 이메일로 보이지 않아, 떼기 전의 조각으로 찾는다. */
    private static boolean personalData(String segment, String name, boolean publicNumber) {
        return !(publicNumber && name.matches("[1-9]\\d*")) && PersonalDataPatterns.found(segment);
    }


    /** 결제나 본인 확인 화면의 이름인가. 화면을 읽지 않은 열기 결과에서는 주소만으로 그 화면을 알아본다. */
    static boolean closedScreen(String segment) {
        return words(segment).anyMatch(word -> paymentWord(word) || IDENTITY_WORD.matcher(word).matches());
    }


    private static boolean paymentWord(String word) {
        String decoded = URLDecoder.decode(word, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return decoded.contains("%") || PAYMENT_WORD.matcher(decoded).find();
    }


    /** 사람이 지은 이름이 아니라 만들어 낸 값처럼 보이는가. 공유 문서와 재설정 주소의 토큰이 이 꼴이다. */
    static boolean random(String segment) {
        if (UUID.matcher(segment).find()) {
            return true;
        }
        int mixed = 0;
        for (String chunk : SEPARATOR.split(segment)) {
            long switches = SWITCH.matcher(chunk).results().count();
            if (LONG_RUN.matcher(chunk).matches() || CAPITAL_RUNS.matcher(chunk).matches()
                || (LONG_MIXED.matcher(chunk).matches() && !NUMBERED.matcher(chunk).matches() && !LETTERED_NUMBER.matcher(chunk).matches())
                || (chunk.length() >= MIN_RANDOM && switches >= RANDOM_SWITCHES && !LETTERS.matcher(chunk).matches())
                || (LETTERS.matcher(chunk).matches() && switches > 1 && chunk.length() < SHORT_WORD * (switches + 1))) {
                return true;
            }
            mixed += ALL_KINDS.matcher(chunk).matches() ? 1 : 0;
        }
        return mixed > 1;
    }


    /** 조각을 기호와 대소문자 경계로 나눈 낱말과, 나누지 않은 조각이다. */
    private static Stream<String> words(String segment) {
        return Stream.concat(Stream.of(segment), WORD_BREAK.splitAsStream(segment)).map(word -> word.toLowerCase(Locale.ROOT));
    }


    private static boolean blocked(String segment, boolean goodsTitle) {
        if (!goodsTitle) {
            return privateSegment(segment) || closedScreen(segment) || words(segment).anyMatch(word -> PRIVATE_PATH_WORD.matcher(word).matches());
        }
        return PRIVATE_KOREAN.matcher(segment.replace(GOODS_KOREAN, "")).find() || words(segment).filter(word -> !GOODS_WORD.matcher(word).matches())
            .anyMatch(word -> PRIVATE_WORD.matcher(word).matches() || PRIVATE_PATH_WORD.matcher(word).matches());
    }


    /** 무엇의 코드인지 모르는 값이 들었는가. 상품 이름 바로 뒤의 코드는 상품 번호다. */
    private static boolean unknownCode(String name, String before, boolean item, boolean blog) {
        if (item) {
            return name.length() > SHORT_CODE && random(name);
        }
        return random(name) || (!blog && code(name)) || (ONE_LETTER.matcher(before).matches() && !name.matches("\\d+"));
    }


    private static boolean code(String name) {
        return SEPARATOR.splitAsStream(name)
            .anyMatch(chunk -> MIXED.matcher(chunk).matches() && !SHORT_NAME.matcher(chunk).matches() && !LETTERED_NUMBER.matcher(chunk).matches());
    }


    /** 낱말이 둘 이상 이어진 상품명이나 글 제목인가. */
    private static boolean title(String name) {
        return List.of(SEPARATOR.split(name)).stream().filter(chunk -> WORD.matcher(chunk).matches()).count() > 1;
    }
}
