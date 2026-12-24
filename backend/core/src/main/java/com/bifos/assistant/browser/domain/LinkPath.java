package com.bifos.assistant.browser.domain;

import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 주소의 경로를 비서에게 줘도 되는지 본다(docs/features/browser/agent-browser/design.md 의 「링크 주소」).
 *
 * <p>번호나 코드가 든 경로는 상품, 글, 분류처럼 공개된 것의 이름 바로 뒤이거나 거기에 이어지는 번호일 때만 준다. 무엇의 번호인지 모르면 주지 않는다. 권한과 개인 값의 낱말 목록은 번호가 없는 주소와 개인 화면을 알아보는 데 함께 쓴다. 여기
 * 있는 이름은 안전 경계의 형식 목록이고 사이트를 구분하지 않는다.
 *
 * @param withheld 주소를 주지 않아야 하는가
 * @param identifies 경로만으로 상품이나 기사 하나를 가리키는가. 상품 이름 바로 뒤의 번호나 기사 번호로 끝날 때만 그렇게 본다
 */
record LinkPath(boolean withheld, boolean identifies) {

    private static final LinkPath WITHHELD = new LinkPath(true, false);
    /** 개인 화면에서 상품 번호로 보기 어려운 자릿수다. 주문 번호는 날짜를 앞에 붙여 길다. */
    private static final Pattern ORDER_LIKE = Pattern.compile("\\d{12,}");
    /** 날짜로 시작하는 긴 번호다. 주문 내역에서 눌러 들어온 화면은 앞 화면을 알 수 없어, 기사와 공지가 아니면 어느 화면에서든 주문 번호로 본다. */
    private static final Pattern DATED_NUMBER = Pattern.compile("(?<!\\d)20\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])[-_]?\\d{4,}");
    private static final Pattern LONG_NUMBER = Pattern.compile("\\d{6,}");
    private static final int SHORT_CODE = 15;

    /** 바로 뒤의 번호를 상품으로 볼 이름이다. */
    private static final Pattern ITEM = Pattern.compile("dp|(?:goods|products?|items?)(?:detail|view)?|prd|prod|pd|sku|catalog");
    private static final Pattern ARTICLE = Pattern.compile("articles?");
    /** 바로 뒤의 번호가 날짜로 시작해도 주문 번호로 보지 않을 공개 글의 이름이다. */
    private static final Pattern NEWS = Pattern.compile("articles?|news|notices?");
    /** 아래에 번호가 붙는 공개 글의 이름이다. */
    private static final Pattern CONTENT = Pattern.compile(
        "p|news|posts?|boards?|bbs|notices?|blog|story|stories|magazine|reviews?|events?|questions?|wiki|entry|threads?|topics?|videos?|watch|movies?|books?|recipes?");
    /** 바로 뒤의 번호만 분류나 가게로 볼 이름이다. */
    private static final Pattern GROUP = Pattern.compile(
        "categor(?:y|ies)|cate|cat|c|brands?|stores?|shops?|sellers?|collections?|display|exhibitions?|planshop|search|tags?|departments?");
    /** 짧은 공유 주소와 문서 주소의 한 글자 이름이다. 뒤에 오는 값이 권한일 수 있다. 모바일(m), 상품이나 글(p), 분류(c)는 뺀다. */
    private static final Pattern ONE_LETTER = Pattern.compile("[abd-lnoq-z]");

    /** 권한이나 개인 값이 따라오는 낱말이다. */
    private static final Pattern PRIVATE_WORD = Pattern.compile(
        "(?:order(?!ly)|guestorder|myorder|mypage|myaccount|account|acct|member|user|customer|invoice|receipt|payment|purchase|checkout|billing|refund|claim"
            + "|reserv|booking|deliver|shipment|parcel|tracking|trace|passw|pwreset|findpw|forgot|recover|reset|changep|emailver|invit|verif|confirm|activat"
            + "|login|signin|signup|unsubscrib|magic|oauth|authoriz|authent|callback|share|signed|session|token).*"
            + "|.*history|auth|sso|otp|od|ord|pw|pwd|join|email|meet");
    /** 뒤의 코드가 권한인 낱말이다. 이 이름의 호스트와 화면은 공개된 곳이 많아 경로에서만 본다. */
    private static final Pattern PRIVATE_CODE = Pattern.compile("gifts?|giftcards?|rsvp|tickets?|coupons?|opt-?out|preferences?");
    private static final Pattern PRIVATE_KOREAN = Pattern.compile("주문|결제|예약|배송조회|비밀번호|초대|인증|마이페이지");

    private static final Pattern WORD_BREAK = Pattern.compile("[^A-Za-z0-9]+|(?<=[a-z0-9])(?=[A-Z])");
    private static final Pattern DIGITS = Pattern.compile("\\d{1,20}");
    private static final Pattern EXTENSION = Pattern.compile("(?i)\\.[a-z]{2,6}$");
    private static final Pattern SEPARATOR = Pattern.compile("[^\\p{L}\\d]+");
    private static final Pattern WORD = Pattern.compile("[A-Za-z]{3,}|[가-힣]{2,}");
    /** 값이 아니라 이름의 일부로 볼 짧은 번호다. 쪽 번호, 판 번호, 연도다. */
    private static final Pattern PLAIN = Pattern.compile("\\p{L}+|\\d{1,3}|(?:19|20)\\d{2}|[A-Za-z]+\\d{1,2}|(?=.*[가-힣])(?!.*\\d{4})[\\p{L}\\d]+");
    /** 제목에 붙어 있으면 주문 번호일 수 있는 긴 번호다. */
    private static final Pattern NUMBER_IN_TITLE = Pattern.compile("\\d{4,}");
    /** 여러 낱말로 된 제목 안에서만 받는 번호와 규격(256gb)이다. */
    private static final Pattern IN_TITLE = Pattern.compile("\\d{1,8}|[A-Za-z\\d]{1,5}");

    private static final Pattern UUID = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    /** 글자 뒤에 숫자만 이어지는 상품 번호다. */
    private static final Pattern NUMBERED = Pattern.compile("[A-Za-z]{0,6}\\d{1,20}");
    /** 글과 분류의 번호다. 글자가 더 섞이면 초대나 쿠폰의 코드일 수 있다. */
    private static final Pattern PUBLIC_NUMBER = Pattern.compile("[A-Za-z]{0,2}\\d{1,20}");
    private static final Pattern PRODUCT_CODE = Pattern.compile("(?=.*\\d)[A-Za-z\\d]{1," + SHORT_CODE + "}");
    private static final Pattern LONG_MIXED = Pattern.compile("(?=.*[A-Za-z])(?=.*\\d)[A-Za-z0-9]{16,}");
    private static final Pattern ALL_KINDS = Pattern.compile("(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).+");
    private static final Pattern LONG_RUN = Pattern.compile("\\d{21,}|[A-Za-z]{32,}");
    private static final Pattern LETTERS = Pattern.compile("[A-Za-z]{6,}");
    /** 숫자와 글자, 소문자와 대문자가 바뀌는 자리다. 낱말 첫 글자의 대문자는 세지 않는다. */
    private static final Pattern SWITCH = Pattern.compile("(?<=\\d)(?=[A-Za-z])|(?<=[A-Za-z])(?=\\d)|(?<=[a-z])(?=[A-Z])");
    private static final int RANDOM_SWITCHES = 4;
    private static final int MIN_RANDOM = 8;
    /** 대문자로 나눈 낱말의 평균 길이가 이보다 짧으면 사람이 지은 이름으로 보지 않는다. */
    private static final double SHORT_WORD = 2.6;


    /**
     * @param segments 퍼센트 인코딩을 푼 경로 조각
     * @param publicHost 호스트 이름이 상품이나 뉴스, 블로그처럼 공개된 것의 이름인가
     * @param personalPage 이 주소가 있던 화면이 주문 내역이나 계정 화면인가
     */
    static LinkPath of(List<String> segments, boolean publicHost, boolean personalPage) {
        List<String> names = segments.stream().filter(each -> !each.isBlank()).map(each -> EXTENSION.matcher(each).replaceFirst("")).toList();
        String before = "";
        Scope scope = publicHost ? Scope.NEXT : Scope.NONE;
        boolean article = false;
        boolean identifies = false;
        for (int at = 0; at < names.size(); at++) {
            String name = names.get(at);
            boolean last = at == names.size() - 1;
            boolean item = ITEM.matcher(before).matches();
            boolean news = article || NEWS.matcher(before).matches();
            // 상품명과 글 제목에는 주문이나 배송 같은 낱말이 흔하다. 긴 번호가 붙으면 주문 번호일 수 있어 제목으로 보지 않는다
            boolean titled = title(name) && !NUMBER_IN_TITLE.matcher(name).find() && (item || (last && publicName(before)));
            if (((privateSegment(name) || privateCode(name)) && !titled) || ONE_LETTER.matcher(before).matches() || !readable(name, item, scope)
                || orderLike(name, item, news, personalPage) || personalData(name, item || news)) {
                return WITHHELD;
            }
            boolean number = NUMBERED.matcher(name).matches();
            identifies = last && ((item && (number || PRODUCT_CODE.matcher(name).matches())) || (article && number));
            boolean passes = number || item || NEWS.matcher(before).matches();
            before = name.toLowerCase(Locale.ROOT);
            article = ARTICLE.matcher(before).matches() || (article && number);
            scope = publicName(before) ? Scope.NEXT : scope != Scope.NONE && passes ? Scope.NUMBERS : Scope.NONE;
        }
        return new LinkPath(false, identifies);
    }


    /** 호스트의 앞 이름이 번호의 뜻을 알려 주는가. 가게와 분류의 이름은 그 안에 무엇이든 둘 수 있어 근거가 아니다. */
    static boolean publicHost(String label) {
        return label.length() > 1 && publicName(label) && !GROUP.matcher(label).matches();
    }


    static boolean privateSegment(String segment) {
        if ("my".equalsIgnoreCase(segment) || PRIVATE_KOREAN.matcher(segment).find()) {
            return true;
        }
        for (String word : WORD_BREAK.split(segment)) {
            if (PRIVATE_WORD.matcher(word.toLowerCase(Locale.ROOT)).matches()) {
                return true;
            }
        }
        // 대소문자를 섞지 않고 뜻으로 나눌 수 없는 이름(MyPage)도 붙여서 한 번 더 본다
        return PRIVATE_WORD.matcher(segment.toLowerCase(Locale.ROOT)).matches();
    }


    /** 주문 번호로 볼 값인가. 기사와 공지의 번호는 날짜로 시작하는 일이 많아 날짜로 가리지 않는다. 개인 화면에서는 상품 자리의 번호도 짧을 때만 상품으로 본다. */
    static boolean orderLike(String value, boolean item, boolean news, boolean personalPage) {
        return (!news && DATED_NUMBER.matcher(value).find())
            || (personalPage && (ORDER_LIKE.matcher(value).find() || (!item && LONG_NUMBER.matcher(value).find())));
    }


    /** 전화번호, 이메일, 카드 번호가 들었는가. 상품과 기사 자리의 번호는 카드 번호의 검증 숫자와 우연히 맞을 수 있어 보지 않는다. */
    static boolean personalData(String value, boolean publicNumber) {
        return !(publicNumber && value.matches("[1-9]\\d*")) && PersonalDataPatterns.found(value);
    }


    /** 사람이 지은 이름이 아니라 만들어 낸 값처럼 보이는가. 공유 문서와 재설정 주소의 토큰이 이 꼴이다. */
    static boolean random(String segment) {
        if (UUID.matcher(segment).find()) {
            return true;
        }
        int mixed = 0;
        for (String chunk : SEPARATOR.split(segment)) {
            long switches = SWITCH.matcher(chunk).results().count();
            if (LONG_RUN.matcher(chunk).matches() || (LONG_MIXED.matcher(chunk).matches() && !NUMBERED.matcher(chunk).matches())
                || (chunk.length() >= MIN_RANDOM && switches >= RANDOM_SWITCHES && !LETTERS.matcher(chunk).matches())
                || (LETTERS.matcher(chunk).matches() && switches > 1 && chunk.length() < SHORT_WORD * (switches + 1))) {
                return true;
            }
            mixed += ALL_KINDS.matcher(chunk).matches() ? 1 : 0;
        }
        return mixed > 1;
    }


    private static boolean publicName(String name) {
        return ITEM.matcher(name).matches() || ARTICLE.matcher(name).matches() || CONTENT.matcher(name).matches() || GROUP.matcher(name).matches();
    }


    private static boolean privateCode(String segment) {
        return Stream.concat(Stream.of(segment), WORD_BREAK.splitAsStream(segment)).anyMatch(word -> PRIVATE_CODE.matcher(word.toLowerCase(Locale.ROOT)).matches());
    }


    /** 뜻을 아는 이름이나 번호인가. 번호와 코드는 공개된 것의 이름 가까이에 있거나 여러 낱말로 된 제목의 일부여야 한다. */
    private static boolean readable(String name, boolean item, Scope scope) {
        if (item && name.length() <= SHORT_CODE) {
            return true;
        }
        if (random(name)) {
            return false;
        }
        if (item || (scope == Scope.NEXT && PUBLIC_NUMBER.matcher(name).matches()) || (scope == Scope.NUMBERS && DIGITS.matcher(name).matches())) {
            return true;
        }
        boolean title = title(name);
        return List.of(SEPARATOR.split(name)).stream()
            .allMatch(chunk -> chunk.isEmpty() || PLAIN.matcher(chunk).matches() || (title && IN_TITLE.matcher(chunk).matches()));
    }


    /** 낱말이 둘 이상 이어진 상품명이나 글 제목인가. */
    private static boolean title(String name) {
        return List.of(SEPARATOR.split(name)).stream().filter(chunk -> WORD.matcher(chunk).matches()).count() > 1;
    }


    /** 공개된 이름이 번호의 근거가 되는 범위다. 뒤쪽 끝까지 두면 {@code /event/entry/<코드>} 같은 권한 주소가 나간다. */
    private enum Scope {
        /** 바로 뒤 조각이다. */
        NEXT,
        /** 바로 뒤 조각에 이어지는 번호다. */
        NUMBERS,
        NONE
    }
}
