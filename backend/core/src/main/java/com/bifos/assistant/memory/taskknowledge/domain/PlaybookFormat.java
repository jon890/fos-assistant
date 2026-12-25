package com.bifos.assistant.memory.taskknowledge.domain;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook.Section;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.shared.util.Sha256;
import java.net.IDN;
import java.net.URI;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 파일 원문과 메타데이터의 공용 형식을 검사한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PlaybookFormat {
    public static final String MAIN = "PLAYBOOK.md";
    /**
     * 사이트가 아닌 브라우저 공통 요령의 예약 key 다. 등록 도메인에서 낸 사이트 key 는 점을 하이픈으로 바꿔 늘 하이픈을 가지므로 실제 사이트와 겹치지 않는다
     * ({@code docs/features/browser/browser-playbook/design.md} 의 「"브라우저 공통" 항목의 자리」).
     */
    public static final String COMMON = "browser";
    /**
     * 공통 요령의 본문 전체를 한 번에 읽은 참조의 절 key 다. 공통 요령 파일 안의 절 key 로는 쓰지 못한다. 사이트 파일은 전에 저장한 {@code all} 절을 그대로
     * 받는다. 공통 요령의 참조는 공통 파일 번호로 가려지므로 사이트 파일의 같은 key 와 섞이지 않는다.
     */
    public static final String ALL = "all";
    /**
     * 약관으로 AI 접속을 금지한 사이트의 절 key 다. 본문 첫 줄이 사용자에게 보일 안내 문장이다
     * ({@code docs/features/browser/login-keep/design.md} 의 「약관 안내」).
     */
    public static final String TERMS = "terms";
    /** 마지막 선택 방식으로 접수한 실행에 쓰는 안내 절이다. */
    public static final String CHOICE_TERMS = "terms-choice";
    /**
     * 연결 화면에 보일 「할 수 있는 일」 요약의 절 key 다. 비서가 읽는 작업 지식에서는 뺀다
     * ({@code docs/features/connectors/connection-guide/design.md} 의 「작업 지식의 요약 절」).
     */
    public static final String SUMMARY = "summary";
    /** 이 사이트에 넣은 로그인 값을 저장하지 않는다는 앞머리 칸이다. 값은 {@link #NEVER} 만 받는다. */
    private static final String LOGIN_VALUES = "login_values";
    private static final String NEVER = "never";
    private static final String FILE_MARKER = "--file--";
    private static final Pattern SITE = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern KEY = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Pattern HEADING = Pattern.compile("(?m)^## ([^\\n]+) \\{#([a-z0-9-]+)}[ \\t]*$");
    private static final Pattern STREET_ADDRESS = Pattern.compile(
        "[가-힣0-9]+(?:대로|로|길)\\s+[0-9]+(?:-[0-9]+)?(?![0-9가-힣]|-[0-9]|\\s*(?:번(?!지)|단계))");
    private static final Pattern ORDER_REFERENCE = Pattern.compile(
        "(?:(?:주문|운송장)\\s*(?:번호[는가]?|#)|\\b(?:order|tracking)\\s*(?:no\\.?|number|id|#))"
            + "\\s*[:=#]?\\s*(?=[A-Z0-9-]*[0-9])[A-Z0-9-]{5,}",
        Pattern.CASE_INSENSITIVE);
    public static final List<String> FILES = List.of(MAIN, "references/access.md",
        "references/flow.md", "references/blocks.md", "references/handoff.md");


    public static String documentKey(String site, String path) {
        require(SITE.matcher(site).matches() && FILES.contains(path), "사이트와 파일 경로");
        String file = MAIN.equals(path) ? "main" : "ref-" + path.substring("references/".length(), path.length() - ".md".length());
        return site + FILE_MARKER + file;
    }


    public static String siteOf(String key) {
        int marker = key.lastIndexOf(FILE_MARKER);
        return marker < 0 ? "" : key.substring(0, marker);
    }


    public static String pathOf(String key) {
        String site = siteOf(key);
        if (!SITE.matcher(site).matches()) {
            return null;
        }
        return FILES.stream().filter(path -> documentKey(site, path).equals(key)).findFirst().orElse(null);
    }


    public static boolean common(String site) {
        return COMMON.equals(site);
    }


    /** 접수 방식에 맞는 약관 안내의 첫 줄이다. 새 절이 없는 사이트는 공통 안내를 쓴다. */
    public static Optional<String> termsNotice(Playbook playbook, boolean lastChoice) {
        return lastChoice ? notice(playbook, CHOICE_TERMS).or(() -> notice(playbook, TERMS)) : notice(playbook, TERMS);
    }


    private static Optional<String> notice(Playbook playbook, String key) {
        return playbook.sections().stream().filter(section -> key.equals(section.key())).findFirst()
            .flatMap(section -> section.body().lines().map(String::strip).filter(line -> !line.isEmpty()).findFirst());
    }


    public static Optional<String> siteKey(String value, List<Playbook> playbooks) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String key = value.strip().toLowerCase(Locale.ROOT);
        if (common(key)) {
            return Optional.of(COMMON);
        }
        if (playbooks.stream().anyMatch(playbook -> playbook.site().equals(key))) {
            return Optional.of(key);
        }
        String host = host(value);
        String match = null;
        int longest = 0;
        for (Playbook playbook : playbooks) {
            for (String domain : playbook.domains()) {
                if (domain.length() > longest && LoginSites.belongs(host, domain)) {
                    match = playbook.site();
                    longest = domain.length();
                }
            }
        }
        return match == null ? LoginSites.site(host).map(PlaybookFormat::domainKey) : Optional.of(match);
    }


    private static String host(String value) {
        String input = value.strip();
        try {
            URI uri = URI.create(input.contains("://") ? input : "https://" + input);
            String authority = uri.getAuthority();
            if (authority == null || uri.getUserInfo() != null || !"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) {
                return "";
            }
            String domain = uri.getHost() == null ? authority : uri.getHost();
            return IDN.toASCII(domain, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }


    private static String domainKey(String domain) {
        String key = domain.replace('.', '-');
        if (domain.contains("-") || key.length() > 64) {
            return key.substring(0, Math.min(57, key.length())) + "-" + Sha256.hex(domain).substring(0, 6);
        }
        return key;
    }


    public static Playbook parse(String site, Map<String, String> files) {
        boolean common = common(site);
        require(SITE.matcher(site).matches() && files.keySet().equals(common ? Set.of(MAIN) : Set.copyOf(FILES)), site);
        String[] main = files.get(MAIN).replace("\r\n", "\n").split("(?m)^---[ \\t]*\\n", 3);
        require(main.length == 3 && main[0].isEmpty(), site);
        Map<String, String> metadata = new LinkedHashMap<>();
        List<String> fields = common ? List.of("site", "title") : List.of("site", "title", "domains", "connector", LOGIN_VALUES);
        for (String line : main[1].strip().split("\\R")) {
            String[] field = line.split(": ", 2);
            require(field.length == 2 && fields.contains(field[0])
                && !field[1].isBlank() && metadata.putIfAbsent(field[0], field[1]) == null, site);
        }
        require(site.equals(metadata.get("site")) && metadata.containsKey("title"), site);
        if (common) {
            // 공통 요령은 PLAYBOOK.md 하나이고 도메인과 플러그인이 없다
            Map<String, Section> sections = new LinkedHashMap<>();
            readSections(site, MAIN, main[2], sections);
            return new Playbook(site, metadata.get("title"), List.of(), null, List.copyOf(sections.values()));
        }
        String domains = metadata.getOrDefault("domains", "");
        require(domains.startsWith("[") && domains.endsWith("]"), site);
        List<String> hosts = List.of(domains.substring(1, domains.length() - 1).split(",\\s*"));
        require(hosts.stream().allMatch(value -> value.equals(host(value)) && LoginSites.site(value).isPresent()), site);
        String connector = metadata.get("connector");
        require(connector == null || validKey(connector), site);
        String loginValues = metadata.get(LOGIN_VALUES);
        require(loginValues == null || NEVER.equals(loginValues), site);

        Map<String, Section> sections = new LinkedHashMap<>();
        for (String file : FILES) {
            String source = files.get(file);
            readSections(site, file, file.equals(MAIN) ? main[2] : source.replace("\r\n", "\n"), sections);
        }
        return new Playbook(site, metadata.get("title"), hosts, connector, List.copyOf(sections.values()), loginValues != null);
    }


    /** {@code PLAYBOOK.md} 의 앞머리에 로그인 값을 저장하지 않는다는 표시가 있는가. 나머지 형식은 검사하지 않는다. */
    public static boolean marksLoginValuesNever(String main) {
        String[] parts = main.replace("\r\n", "\n").split("(?m)^---[ \\t]*\\n", 3);
        return parts.length > 1 && parts[1].lines().map(String::strip).anyMatch((LOGIN_VALUES + ": " + NEVER)::equals);
    }


    /** 저장된 파일 한 버전에서 그 절의 본문만 꺼낸다. 그 버전에 절이 없으면 빈 값이다. */
    public static Optional<String> sectionBody(String site, String path, String content, String key) {
        String source = content.replace("\r\n", "\n");
        if (MAIN.equals(path)) {
            String[] main = source.split("(?m)^---[ \\t]*\\n", 3);
            require(main.length == 3, site);
            source = main[2];
        }
        Map<String, Section> sections = new LinkedHashMap<>();
        readSections(site, path, source, sections);
        return Optional.ofNullable(sections.get(key)).map(Section::body);
    }


    private static void readSections(String site, String file, String source, Map<String, Section> sections) {
        var matcher = HEADING.matcher(source);
        require(matcher.find() && source.substring(0, matcher.start()).isBlank(), site + "/" + file);
        boolean more;
        do {
            String key = matcher.group(2);
            String title = matcher.group(1).strip();
            int start = matcher.end();
            more = matcher.find();
            String body = source.substring(start, more ? matcher.start() : source.length()).strip();
            require(validKey(key) && !"index".equals(key) && !(common(site) && ALL.equals(key)) && !body.isEmpty() && body.lines().noneMatch(line -> line.startsWith("## ")),
                site + "/" + file);
            require(sections.putIfAbsent(key, new Section(key, title, file, body)) == null, site + "#" + key);
        } while (more);
    }


    public static void validateContent(String subject, String content) {
        require(!containsPrivateData(content), subject + " (개인 정보가 들어 있습니다)");
    }


    public static boolean containsPrivateData(String content) {
        String text = Normalizer.normalize(content, Normalizer.Form.NFKC);
        return MemorySecrets.present(text) || PersonalDataPatterns.found(text)
            || STREET_ADDRESS.matcher(text).find() || ORDER_REFERENCE.matcher(text).find();
    }


    public static boolean validSection(String section) {
        return section != null && validKey(section) && !"index".equals(section);
    }


    private static boolean validKey(String value) {
        return value.length() <= 32 && KEY.matcher(value).matches();
    }


    private static void require(boolean valid, String subject) {
        if (!valid) {
            throw new IllegalArgumentException("잘못된 작업 지식 파일: " + subject);
        }
    }
}
