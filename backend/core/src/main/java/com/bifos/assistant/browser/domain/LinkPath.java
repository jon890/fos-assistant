package com.bifos.assistant.browser.domain;

import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 주소의 경로를 비서에게 줘도 되는지 본다(docs/features/browser/agent-browser/design.md 의 「링크 주소」).
 *
 * <p>뜻을 모르는 코드와 토큰, 연락처, 상품 자리의 주문 번호처럼 값의 꼴이 개인 값이면 막고, 숫자만인 번호는 준다. 주소의 낱말로 어떤 화면인지 정하지 않는다. 상품과 기사의 이름은 바로 뒤의 번호를 읽는 데만 쓴다.
 *
 * @param withheld 주소를 주지 않아야 하는가
 * @param identifies 경로만으로 상품이나 기사 하나를 가리키는가. 상품 이름 바로 뒤의 번호나 기사 번호로 끝날 때만 그렇게 본다
 */
record LinkPath(boolean withheld, boolean identifies) {

    private static final LinkPath WITHHELD = new LinkPath(true, false);
    private static final String DATED = "20\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])";
    /** 날짜로 시작하는 긴 번호다. 주문 내역에서 눌러 들어온 화면은 앞 화면을 알 수 없어, 상품 자리에 있으면 어느 화면에서든 주문 번호로 본다. */
    private static final Pattern DATED_NUMBER = Pattern.compile("(?<!\\d)" + DATED + "[-_]?\\d{4,}");
    private static final Pattern STARTS_WITH_DATE = Pattern.compile(DATED + "\\d*");
    private static final int SHORT_CODE = 15;

    /** 바로 뒤의 번호를 상품으로 볼 이름이다. */
    private static final Pattern ITEM = Pattern.compile("dp|(?:goods|products?|items?)(?:detail|view)?|prd|prod|pd|sku|catalog");
    private static final Pattern ARTICLE = Pattern.compile("articles?");
    /** 짧은 공유 주소와 문서 주소의 한 글자 이름이다. 뒤에 오는 값이 권한일 수 있다. 모바일(m), 상품이나 글(p), 분류(c)는 뺀다. */
    private static final Pattern ONE_LETTER = Pattern.compile("[abd-lnoq-z]");

    private static final Pattern EXTENSION = Pattern.compile("(?i)\\.[a-z]{2,6}$");
    private static final Pattern SEPARATOR = Pattern.compile("[^\\p{L}\\d]+");
    /** 블로그처럼 계정 이름 바로 뒤에 글의 긴 번호가 오는 두 조각 경로다. */
    private static final Pattern BLOG_NAME = Pattern.compile("[a-z\\d]+");
    private static final Pattern BLOG_POST = Pattern.compile("\\d{10,}");
    private static final Pattern MIXED = Pattern.compile("(?=.*\\d)(?=.*[A-Za-z])[A-Za-z\\d]+");
    /** 글자와 숫자가 섞여도 코드로 보지 않을 짧은 이름(v2, top10)이다. */
    private static final Pattern SHORT_NAME = Pattern.compile("[a-z]{1,6}\\d{1,2}");
    /** 글자가 조금 붙은 번호다. 통신사 이름이 앞에 붙은 기사 번호, 글자 한 자가 앞이나 뒤에 붙은 번호다. */
    private static final Pattern LETTERED_NUMBER = Pattern.compile("[A-Z]{1,6}" + DATED + "\\d{4,12}|[A-Za-z]\\d{1,20}|\\d{1,20}[A-Za-z]");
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


    /** @param segments 퍼센트 인코딩을 푼 경로 조각 */
    static LinkPath of(List<String> segments) {
        List<String> names = segments.stream().filter(each -> !each.isBlank()).toList();
        boolean blog = names.size() == 2 && BLOG_NAME.matcher(withoutExtension(names.getFirst())).matches()
            && BLOG_POST.matcher(withoutExtension(names.getLast())).matches();
        String before = "";
        boolean article = false;
        boolean identifies = false;
        for (int at = 0; at < names.size(); at++) {
            String name = withoutExtension(names.get(at));
            boolean item = ITEM.matcher(before).matches();
            if (unknownCode(name, before, item, blog) || (item && orderLike(name))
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


    /** 상품 자리의 값이 주문 번호로 볼 날짜로 시작하는 긴 번호인가. */
    static boolean orderLike(String value) {
        return DATED_NUMBER.matcher(value).find();
    }


    /** 전화번호, 이메일, 카드 번호가 들었는가. 상품 자리의 번호와 날짜로 시작하는 번호는 카드 번호의 검증 숫자와 우연히 맞을 수 있어 보지 않는다. */
    static boolean personalData(String value, boolean publicNumber) {
        return personalData(value, value, publicNumber);
    }


    /** 이메일의 {@code .com} 을 파일 확장자로 떼면 이메일로 보이지 않아, 떼기 전의 조각으로 찾는다. */
    private static boolean personalData(String segment, String name, boolean publicNumber) {
        return !(publicNumber && name.matches("[1-9]\\d*")) && PersonalDataPatterns.found(segment);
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
}
