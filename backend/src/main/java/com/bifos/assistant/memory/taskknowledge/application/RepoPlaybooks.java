package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.shared.util.Sha256;
import java.io.IOException;
import java.net.IDN;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;

/** 배포 묶음의 작업 지식을 한 번 검증하고 실행에서는 검증된 절만 낸다. */
@Component
public class RepoPlaybooks {
    private static final Pattern KEY = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Pattern HEADING = Pattern.compile("(?m)^## ([^\\n]+) \\{#([a-z0-9-]+)}[ \\t]*$");
    private static final List<String> FILES = List.of("PLAYBOOK.md", "references/access.md",
        "references/flow.md", "references/blocks.md", "references/handoff.md");

    private final List<Playbook> playbooks;


    public RepoPlaybooks(ResourcePatternResolver resources) throws IOException {
        Map<String, Map<String, String>> sites = new LinkedHashMap<>();
        for (Resource file : resources.getResources("classpath*:playbooks/**/*.md")) {
            String url = file.getURL().toExternalForm();
            String[] name = url.substring(url.lastIndexOf("/playbooks/") + "/playbooks/".length()).split("/", 2);
            require(name.length == 2 && validKey(name[0]) && FILES.contains(name[1]), url);
            String body = file.getContentAsString(StandardCharsets.UTF_8);
            require(sites.computeIfAbsent(name[0], ignored -> new LinkedHashMap<>()).putIfAbsent(name[1], body) == null, url);
        }
        require(!sites.isEmpty(), "playbooks");
        playbooks = sites.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(entry -> parse(entry.getKey(), entry.getValue())).toList();
    }


    public List<Playbook> all() {
        return playbooks;
    }


    public Optional<Playbook> find(String site) {
        return playbooks.stream().filter(playbook -> playbook.site().equals(site)).findFirst();
    }


    public List<String> sitesForConnector(String connector) {
        return playbooks.stream().filter(playbook -> connector.equals(playbook.connector())).map(Playbook::site).toList();
    }


    public Optional<String> siteKey(String site) {
        if (site == null || site.isBlank()) {
            return Optional.empty();
        }
        var known = find(site.strip().toLowerCase(Locale.ROOT));
        if (known.isPresent()) {
            return known.map(Playbook::site);
        }
        String host = host(site);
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
        return match == null ? LoginSites.site(host).map(RepoPlaybooks::domainKey) : Optional.of(match);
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


    private static Playbook parse(String site, Map<String, String> files) {
        require(files.keySet().containsAll(FILES), site);
        String[] main = files.get(FILES.getFirst()).replace("\r\n", "\n").split("(?m)^---[ \\t]*\\n", 3);
        require(main.length == 3 && main[0].isEmpty(), site);
        Map<String, String> metadata = new LinkedHashMap<>();
        for (String line : main[1].strip().split("\\R")) {
            String[] field = line.split(": ", 2);
            require(field.length == 2 && List.of("site", "title", "domains", "connector").contains(field[0])
                && !field[1].isBlank() && metadata.putIfAbsent(field[0], field[1]) == null, site);
        }
        require(site.equals(metadata.get("site")) && metadata.containsKey("title"), site);
        String domains = metadata.getOrDefault("domains", "");
        require(domains.startsWith("[") && domains.endsWith("]"), site);
        List<String> hosts = List.of(domains.substring(1, domains.length() - 1).split(",\\s*"));
        require(hosts.stream().allMatch(value -> value.equals(host(value)) && LoginSites.site(value).isPresent()), site);
        String connector = metadata.get("connector");
        require(connector == null || validKey(connector), site);

        MessageDigest digest = Sha256.newDigest();
        Map<String, Section> sections = new LinkedHashMap<>();
        for (String file : FILES) {
            String source = files.get(file);
            digest.update(source.getBytes(StandardCharsets.UTF_8));
            digest.update((byte)0);
            readSections(site, file, file.equals(FILES.getFirst()) ? main[2] : source.replace("\r\n", "\n"), sections);
        }
        String version = HexFormat.of().formatHex(digest.digest(), 0, 4);
        return new Playbook(site, metadata.get("title"), hosts, connector, version, List.copyOf(sections.values()));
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
            require(validKey(key) && !"index".equals(key) && !body.isEmpty() && body.lines().noneMatch(line -> line.startsWith("## ")),
                site + "/" + file);
            require(sections.putIfAbsent(key, new Section(key, title, file, body)) == null, site + "#" + key);
        } while (more);
    }


    private static boolean validKey(String value) {
        return value.length() <= 32 && KEY.matcher(value).matches();
    }


    private static void require(boolean valid, String subject) {
        if (!valid) {
            throw new IllegalStateException("잘못된 작업 지식 파일: " + subject);
        }
    }


    public record Playbook(String site, String title, List<String> domains, String connector, String version, List<Section> sections) {

        public String ref(String section) {
            return "repo:" + site + "#" + section;
        }
    }

    public record Section(String key, String title, String file, String body) {
    }
}
