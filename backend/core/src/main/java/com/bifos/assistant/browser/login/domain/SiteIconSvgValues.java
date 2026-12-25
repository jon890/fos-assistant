package com.bifos.assistant.browser.login.domain;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SVG 속성 값의 문법을 라이브러리보다 먼저 끝까지 확인한다. 여기에 적은 이름과 문법만 받고 나머지는 거절한다.
 *
 * <p>라이브러리의 해석기에는 읽지 못한 글자에서 끝나지 않는 자리가 있다. 그 글자를 하나씩 막지 않고, 문법에 맞는 값만 넘겨 그 자리에 가지 못하게 한다. 값마다 앞에서 뒤로 한 번만
 * 읽는다. 숫자와 선분의 개수는 문서 전체에서 세므로 문서마다 새로 만든다.
 */
final class SiteIconSvgValues {

    private static final int MAX_NUMBERS = 30_000;
    private static final int MAX_SEGMENTS = 10_000;
    private static final int MAX_NUMBER_CHARS = 32;
    private static final double MAX_NUMBER = 1_000_000;
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_.:-]{1,128}");
    private static final Pattern HEX = Pattern.compile("#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})");
    private static final Pattern PLAIN = Pattern.compile("[\\w .-]{0,64}");
    private static final Pattern ASPECT_RATIO = Pattern.compile("none|x(?:Min|Mid|Max)Y(?:Min|Mid|Max)(?: (?:meet|slice))?");
    private static final Set<String> UNITS = Set.of("", "%", "px", "em", "pt", "pc", "mm", "cm", "in");

    /** 칠과 획에서만 색으로 읽는 낱말이다. */
    private static final Set<String> PAINTS = Set.of("none", "transparent", "currentcolor");
    /** 라이브러리가 아는 색 이름이다. 모르는 이름은 조용히 다른 색으로 그려져 받지 않는다. */
    private static final Set<String> COLORS = Set.of(
        "aliceblue", "antiquewhite", "aqua", "aquamarine", "azure", "beige", "bisque", "black", "blanchedalmond", "blue", "blueviolet",
        "brown", "burlywood", "cadetblue", "chartreuse", "chocolate", "coral", "cornflowerblue", "cornsilk", "crimson", "cyan", "darkblue",
        "darkcyan", "darkgoldenrod", "darkgray", "darkgrey", "darkgreen", "darkkhaki", "darkmagenta", "darkolivegreen", "darkorange",
        "darkorchid", "darkred", "darksalmon", "darkseagreen", "darkslateblue", "darkslategray", "darkslategrey", "darkturquoise",
        "darkviolet", "deeppink", "deepskyblue", "dimgray", "dimgrey", "dodgerblue", "firebrick", "floralwhite", "forestgreen", "fuchsia",
        "gainsboro", "ghostwhite", "gold", "goldenrod", "gray", "grey", "green", "greenyellow", "honeydew", "hotpink", "indianred",
        "indigo", "ivory", "khaki", "lavender", "lavenderblush", "lawngreen", "lemonchiffon", "lightblue", "lightcoral", "lightcyan",
        "lightgoldenrodyellow", "lightgray", "lightgrey", "lightgreen", "lightpink", "lightsalmon", "lightseagreen", "lightskyblue",
        "lightslategray", "lightslategrey", "lightsteelblue", "lightyellow", "lime", "limegreen", "linen", "magenta", "maroon",
        "mediumaquamarine", "mediumblue", "mediumorchid", "mediumpurple", "mediumseagreen", "mediumslateblue", "mediumspringgreen",
        "mediumturquoise", "mediumvioletred", "midnightblue", "mintcream", "mistyrose", "moccasin", "navajowhite", "navy", "oldlace",
        "olive", "olivedrab", "orange", "orangered", "orchid", "palegoldenrod", "palegreen", "paleturquoise", "palevioletred",
        "papayawhip", "peachpuff", "peru", "pink", "plum", "powderblue", "purple", "red", "rosybrown", "royalblue", "saddlebrown",
        "salmon", "sandybrown", "seagreen", "seashell", "sienna", "silver", "skyblue", "slateblue", "slategray", "slategrey", "snow",
        "springgreen", "steelblue", "tan", "teal", "thistle", "tomato", "turquoise", "violet", "wheat", "white", "whitesmoke", "yellow",
        "yellowgreen");

    private int numbers;
    private int segments;


    /** 라이브러리가 읽지 않는 이름은 값을 보지 않는다. 자르기({@code clip-path})는 작은 문서로도 끝나지 않는 계산으로 이어져 이름부터 받지 않는다. */
    boolean attribute(String name, String raw) {
        String value = raw.trim();
        return switch (name) {
            case "d" -> new Cursor(value).path();
            case "points" -> {
                // 라이브러리는 빈칸과 쉼표로만 나눈다. 붙여 적은 숫자를 넘기면 다른 도형이 된다.
                int count = new Cursor(value).list("", '\0');
                yield count > 0 && count % 2 == 0;
            }
            case "transform", "gradientTransform" -> new Cursor(value).transforms();
            case "viewBox" -> new Cursor(value).list("", '\0') == 4;
            case "x", "y", "x1", "y1", "x2", "y2", "cx", "cy", "fx", "fy" -> measure(value, UNITS, -MAX_NUMBER);
            case "width", "height", "r", "rx", "ry" -> measure(value, UNITS, 0);
            case "offset" -> ratio(value);
            case "href" -> value.startsWith("#") && name(value.substring(1));
            case "id" -> name(value);
            case "gradientUnits" -> Set.of("userSpaceOnUse", "objectBoundingBox").contains(value);
            case "spreadMethod" -> Set.of("pad", "reflect", "repeat").contains(value);
            case "preserveAspectRatio" -> ASPECT_RATIO.matcher(value).matches();
            case "style" -> style(value);
            case "class", "version", "baseProfile", "role", "focusable", "lang", "shape-rendering", "image-rendering", "text-rendering" -> true;
            default -> name.startsWith("data-") || name.startsWith("aria-") || declaration(name, value);
        };
    }


    /** 라이브러리는 선언을 같은 이름의 속성으로 덮어쓴다. 도형({@code d})이나 주소({@code href})는 선언으로 받지 않는다. */
    private boolean style(String value) {
        String[] parts = value.split(";", -1);
        for (int i = 0; i < parts.length; i++) {
            // 가운데에 빈 선언이 있으면 라이브러리가 선언을 모두 버린다. 마지막 구분자 뒤만 비워 둘 수 있다.
            if (i == parts.length - 1 && parts[i].isBlank()) {
                return true;
            }
            int colon = parts[i].indexOf(':');
            // 라이브러리는 값 앞의 전각 공백은 지우지만 값 끝의 것은 값에 남긴다. 끝까지 지우고 확인하면 확인한 값과 그리는 값이 달라진다.
            if (colon < 0 || !declaration(parts[i].substring(0, colon).strip(), parts[i].substring(colon + 1).stripLeading().trim())) {
                return false;
            }
        }
        return true;
    }


    private boolean declaration(String name, String value) {
        return switch (name) {
            case "fill", "stroke" -> color(value) || PAINTS.contains(value.toLowerCase(Locale.ROOT))
                || value.startsWith("url(#") && value.endsWith(")") && name(value.substring(5, value.length() - 1));
            case "color", "stop-color" -> color(value);
            case "opacity", "fill-opacity", "stroke-opacity", "stop-opacity" -> ratio(value);
            case "fill-rule", "clip-rule" -> Set.of("nonzero", "evenodd").contains(value);
            case "stroke-width" -> measure(value, UNITS, 0);
            case "stroke-dashoffset" -> measure(value, UNITS, -MAX_NUMBER);
            case "stroke-miterlimit" -> measure(value, Set.of(""), 1);
            // 점선은 간격이 짧을수록 획 수가 끝없이 늘어난다.
            case "stroke-dasharray" -> "none".equals(value);
            case "stroke-linecap" -> Set.of("butt", "round", "square").contains(value);
            case "stroke-linejoin" -> Set.of("miter", "round", "bevel").contains(value);
            case "display" -> Set.of("inline", "block", "none").contains(value);
            case "visibility" -> Set.of("visible", "hidden", "collapse").contains(value);
            case "enable-background" -> PLAIN.matcher(value).matches();
            default -> false;
        };
    }


    private boolean color(String value) {
        if (value.startsWith("rgb(") || value.startsWith("rgba(")) {
            var cursor = new Cursor(value);
            cursor.at = value.indexOf('(') + 1;
            cursor.percents = true;
            int count = cursor.list("", ')');
            return count == (value.startsWith("rgba") ? 4 : 3) && cursor.at == value.length() - 1;
        }
        return HEX.matcher(value).matches() || COLORS.contains(value.toLowerCase(Locale.ROOT));
    }


    private boolean ratio(String value) {
        return measure(value, Set.of("", "%"), 0);
    }


    private boolean measure(String value, Set<String> units, double least) {
        var cursor = new Cursor(value);
        return cursor.number() && cursor.last >= least && units.contains(value.substring(cursor.at));
    }


    private static boolean name(String value) {
        return NAME.matcher(value).matches();
    }


    /** 값 하나를 앞에서 뒤로 읽는 자리다. 참을 돌려준 읽기는 반드시 한 글자 이상 나아간다. */
    private final class Cursor {

        private final String text;
        private int at;
        private double last;
        private boolean percents;


        Cursor(String text) {
            this.text = text;
        }


        boolean path() {
            spaces();
            for (boolean first = true; at < text.length(); first = false) {
                char command = Character.toLowerCase(text.charAt(at++));
                int count = switch (command) {
                    case 'm', 'l', 't' -> 2;
                    case 'h', 'v' -> 1;
                    case 's', 'q' -> 4;
                    case 'c' -> 6;
                    case 'a' -> 7;
                    case 'z' -> 0;
                    default -> -1;
                };
                if (count < 0 || first && command != 'm') {
                    return false;
                }
                spaces();
                do {
                    if (++segments > MAX_SEGMENTS || !arguments(count)) {
                        return false;
                    }
                } while (count > 0 && another());
            }
            return true;
        }


        private boolean arguments(int count) {
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    separator();
                }
                if (!(count == 7 && (i == 3 || i == 4) ? flag() : number())) {
                    return false;
                }
            }
            return true;
        }


        /** 명령 글자가 다시 나오지 않으면 같은 명령의 인자가 이어진 것이다. 쉼표 뒤에는 반드시 인자가 와야 한다. */
        private boolean another() {
            return separator() || at < text.length() && !Character.isLetter(text.charAt(at));
        }


        private boolean flag() {
            return at < text.length() && "01".indexOf(text.charAt(at++)) >= 0;
        }


        boolean transforms() {
            spaces();
            boolean comma = false;
            while (at < text.length()) {
                int open = text.indexOf('(', at);
                if (open < 0) {
                    return false;
                }
                String function = text.substring(at, open);
                at = open + 1;
                int count = list("+-", ')');
                boolean known = switch (function) {
                    case "matrix" -> count == 6;
                    case "translate", "scale" -> count == 1 || count == 2;
                    case "rotate" -> count == 1 || count == 3;
                    case "skewX", "skewY" -> count == 1;
                    default -> false;
                };
                if (!known) {
                    return false;
                }
                at++;
                comma = separator();
            }
            return !comma;
        }


        /** 숫자의 개수를 준다. {@code joins} 의 글자로 시작하는 숫자는 사이를 띄우지 않아도 된다. 문법에 맞지 않으면 -1 이다. */
        int list(String joins, char close) {
            int count = 0;
            boolean apart = true;
            boolean comma = false;
            spaces();
            while (at < text.length() && text.charAt(at) != close) {
                if (!apart && joins.indexOf(text.charAt(at)) < 0 || !number()) {
                    return -1;
                }
                count++;
                int end = at;
                comma = separator();
                apart = at > end;
            }
            return comma || close != '\0' && at == text.length() ? -1 : count;
        }


        /** 앞에 0 을 붙인 숫자와 점으로 끝나는 숫자는 라이브러리가 다르게 나눠 읽어 받지 않는다. */
        boolean number() {
            int start = at;
            if (at < text.length() && (text.charAt(at) == '+' || text.charAt(at) == '-')) {
                at++;
            }
            int whole = at;
            digits();
            int length = at - whole;
            if (length > 1 && text.charAt(whole) == '0') {
                return false;
            }
            if (at + 1 < text.length() && text.charAt(at) == '.' && digit(at + 1)) {
                at++;
                digits();
            } else if (length == 0) {
                return false;
            }
            if (at < text.length() && text.charAt(at) == 'e') {
                int sign = at + 1 < text.length() && (text.charAt(at + 1) == '+' || text.charAt(at + 1) == '-') ? 1 : 0;
                if (digit(at + 1 + sign)) {
                    at += 1 + sign;
                    digits();
                }
            }
            if (at - start > MAX_NUMBER_CHARS) {
                return false;
            }
            last = Double.parseDouble(text.substring(start, at));
            if (percents && at < text.length() && text.charAt(at) == '%') {
                at++;
            }
            return ++numbers <= MAX_NUMBERS && Math.abs(last) <= MAX_NUMBER;
        }


        private void digits() {
            while (digit(at)) {
                at++;
            }
        }


        private boolean digit(int index) {
            return index < text.length() && text.charAt(index) >= '0' && text.charAt(index) <= '9';
        }


        private void spaces() {
            while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) {
                at++;
            }
        }


        /** 빈칸과 쉼표 하나까지 지나가고, 쉼표가 있었는지 준다. */
        private boolean separator() {
            spaces();
            boolean comma = at < text.length() && text.charAt(at) == ',';
            if (comma) {
                at++;
                spaces();
            }
            return comma;
        }
    }
}
