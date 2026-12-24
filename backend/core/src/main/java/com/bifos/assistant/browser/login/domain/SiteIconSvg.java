package com.bifos.assistant.browser.login.domain;

import com.github.weisj.jsvg.SVGDocument;
import com.github.weisj.jsvg.parser.DocumentLimits;
import com.github.weisj.jsvg.parser.LoaderContext;
import com.github.weisj.jsvg.parser.SVGLoader;
import com.github.weisj.jsvg.parser.resources.ResourcePolicy;
import com.github.weisj.jsvg.renderer.NullPlatformSupport;
import com.github.weisj.jsvg.renderer.output.Output;
import com.github.weisj.jsvg.renderer.output.impl.Graphics2DOutput;
import com.github.weisj.jsvg.view.ViewBox;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.Attribute;
import javax.xml.stream.events.StartElement;
import javax.xml.stream.events.XMLEvent;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 공개로 받은 SVG 를 작은 그림으로 그린다. 허용한 도형만 든 문서인지 먼저 훑고, 하나라도 벗어나면 일부만 그리지 않고 버린다.
 *
 * <p>외부 주소, 파일, 스크립트, 글꼴은 읽지 않는다. 그리는 일은 이 스레드에서 하고 도형마다 시간과 좌표를 확인하므로 멈춘 작업이 뒤에 남지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SiteIconSvg {

    private static final String SVG = "http://www.w3.org/2000/svg";
    private static final int MAX_ELEMENTS = 500;
    private static final int MAX_DEPTH = 20;
    /** 겹쳐 쓰는 깊이가 이 값이면 요소 상한 안에서 도형 수가 int 를 넘지 않아 라이브러리의 도형 수 상한이 그대로 듣는다. */
    private static final int MAX_USE_DEPTH = 2;
    private static final int MAX_SIDE = 4_096;
    /** 그릴 자리의 픽셀 좌표 상한이다. 곡선을 나누는 횟수가 좌표 크기를 따라 늘어난다. */
    private static final double MAX_COORDINATE = 10_000;
    private static final long MAX_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final Set<String> SHAPES = Set.of("path", "rect", "circle", "ellipse", "line", "polyline", "polygon");
    private static final Set<String> STRUCTURE = Set.of("g", "defs", "use", "lineargradient", "radialgradient", "stop", "title", "desc", "metadata");
    /** 자르기는 도형을 합치는 계산({@code Area})으로 이어져 작은 문서로도 끝나지 않을 수 있고, 획 모양을 미리 계산하는 선언은 좌표 확인을 건너뛴다. */
    private static final Set<String> REFUSED_ATTRIBUTES = Set.of("clip-path", "vector-effect");
    /**
     * {@code style} 속성으로 받는 선언이다. 라이브러리는 선언을 같은 이름의 속성으로 덮어쓰므로, 도형({@code d})이나 주소({@code href})처럼 속성에서 확인한
     * 값을 바꾸는 이름은 넣지 않는다.
     */
    private static final Set<String> STYLES = Set.of("color", "display", "visibility", "opacity", "fill", "fill-opacity", "fill-rule", "clip-rule",
        "stroke", "stroke-opacity", "stroke-width", "stroke-linecap", "stroke-linejoin", "stroke-miterlimit", "stroke-dasharray",
        "stroke-dashoffset", "stop-color", "stop-opacity");
    private static final DocumentLimits LIMITS = new DocumentLimits(MAX_DEPTH, MAX_USE_DEPTH, MAX_ELEMENTS);


    /** XML 의 첫 글자로만 가른다. SVG 인지는 뿌리 요소로 다시 확인한다. */
    static boolean looksLikeXml(byte[] body) {
        int at = body.length >= 3 && body[0] == (byte)0xef && body[1] == (byte)0xbb && body[2] == (byte)0xbf ? 3 : 0;
        while (at < body.length && Character.isWhitespace(body[at])) {
            at++;
        }
        return at < body.length && body[at] == '<';
    }


    /** 가로와 세로 중 긴 쪽을 {@code side} 로 맞춘다. 문서에 적힌 크기로는 그림 메모리를 잡지 않는다. */
    static Optional<BufferedImage> draw(byte[] body, int side, LongSupplier nanoTime) {
        var deadline = new Deadline(nanoTime, nanoTime.getAsLong() + MAX_NANOS);
        try {
            String text = checked(body, deadline);
            // 훑을 때와 같은 해석기로 같은 글을 다시 읽어, 확인한 내용과 그리는 내용이 갈리지 않는다.
            SVGDocument document = new SVGLoader().load(() -> reader(text), null, LoaderContext.builder()
                .externalResourcePolicy(ResourcePolicy.DENY_ALL).documentLimits(LIMITS).build());
            if (document == null) {
                return Optional.empty();
            }
            ViewBox box = document.viewBox();
            require(side(box.width) && side(box.height) && document.size().width <= MAX_SIDE && document.size().height <= MAX_SIDE);
            double scale = side / (double)Math.max(box.width, box.height);
            var image = new BufferedImage(Math.max(1, (int)Math.round(box.width * scale)), Math.max(1, (int)Math.round(box.height * scale)),
                BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = image.createGraphics();
            try {
                graphics.setColor(Color.BLACK);
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                document.renderWithPlatform(NullPlatformSupport.INSTANCE, new BoundedOutput(graphics, deadline),
                    new ViewBox(image.getWidth(), image.getHeight()));
            } finally {
                graphics.dispose();
            }
            return visible(image) ? Optional.of(image) : Optional.empty();
        } catch (CharacterCodingException | XMLStreamException | RuntimeException invalid) {
            return Optional.empty();
        }
    }


    /** 라이브러리에 넘겨도 되는 글을 준다. 받지 않는 문서는 여기서 예외로 끝나 라이브러리가 읽지 않는다. */
    static String checked(byte[] body, Deadline deadline) throws CharacterCodingException, XMLStreamException {
        String text = decode(body);
        check(text, deadline);
        return text;
    }


    /** UTF-8 만 받는다. 문서가 밝힌 인코딩을 따르면 여기서 찾은 엔티티 선언과 해석기가 읽는 내용이 달라질 수 있다. */
    private static String decode(byte[] body) throws CharacterCodingException {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
        return text.startsWith("\ufeff") ? text.substring(1) : text;
    }


    private static XMLEventReader reader(String text) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        return factory.createXMLEventReader(new StringReader(text));
    }


    private static void check(String text, Deadline deadline) throws XMLStreamException {
        // 그리기 도구가 흔히 남기는 DOCTYPE 은 받되 해석기가 풀지 않는다. 엔티티를 선언한 문서는 쓰는지 보지 않고 버린다.
        require(!text.contains("<!ENTITY"));
        XMLEventReader events = reader(text);
        int elements = 0;
        int depth = 0;
        int foreign = 0;
        while (events.hasNext()) {
            deadline.check();
            XMLEvent event = events.nextEvent();
            require(!event.isEntityReference());
            if (event.isStartElement()) {
                StartElement element = event.asStartElement();
                depth++;
                require(++elements <= MAX_ELEMENTS && depth <= MAX_DEPTH);
                String space = element.getName().getNamespaceURI();
                // 그리기 도구가 남긴 다른 이름공간의 자료는 그리는 쪽도 통째로 건너뛴다.
                if (foreign > 0 || !space.isEmpty() && !SVG.equals(space)) {
                    require(depth > 1);
                    foreign++;
                    continue;
                }
                String tag = element.getName().getLocalPart().toLowerCase(Locale.ROOT);
                require(depth == 1 ? "svg".equals(tag) : SHAPES.contains(tag) || STRUCTURE.contains(tag));
                checkAttributes(element);
            } else if (event.isEndElement()) {
                depth--;
                foreign = Math.max(0, foreign - 1);
            }
        }
    }


    private static void checkAttributes(StartElement element) {
        for (var attributes = element.getAttributes(); attributes.hasNext();) {
            Attribute attribute = attributes.next();
            String name = attribute.getName().getLocalPart().toLowerCase(Locale.ROOT);
            String value = attribute.getValue();
            require(!REFUSED_ATTRIBUTES.contains(name) && (!"href".equals(name) || value.strip().startsWith("#")));
            checkAddresses(value.toLowerCase(Locale.ROOT));
            if ("style".equals(name)) {
                checkStyle(value);
            }
        }
    }


    /** 이름을 감추는 주석과 이스케이프, 묶음을 받지 않아 여기서 나눈 선언이 라이브러리가 읽는 선언과 같다. */
    private static void checkStyle(String style) {
        require(!style.contains("/*") && style.chars().noneMatch(letter -> letter == '\\' || letter == '@' || letter == '{' || letter == '}'));
        for (String declaration : style.split(";")) {
            int colon = declaration.indexOf(':');
            require(declaration.isBlank() || colon > 0 && STYLES.contains(declaration.substring(0, colon).strip()));
        }
    }


    private static void checkAddresses(String lower) {
        for (int at = lower.indexOf("url("); at >= 0; at = lower.indexOf("url(", at)) {
            at += "url(".length();
            while (at < lower.length() && (Character.isWhitespace(lower.charAt(at)) || lower.charAt(at) == '\'' || lower.charAt(at) == '"')) {
                at++;
            }
            require(at < lower.length() && lower.charAt(at) == '#');
        }
    }


    private static boolean side(float value) {
        return value > 0 && value <= MAX_SIDE;
    }


    private static boolean visible(BufferedImage image) {
        return Arrays.stream(image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth())).anyMatch(pixel -> pixel >>> 24 != 0);
    }


    private static void require(boolean allowed) {
        if (!allowed) {
            throw new IllegalArgumentException("받지 않는 SVG 다");
        }
    }


    record Deadline(LongSupplier nanoTime, long nanos) {

        void check() {
            require(nanoTime.getAsLong() - nanos < 0 && !Thread.currentThread().isInterrupted());
        }
    }

    /** 변환과 다시 쓰기를 모두 적용한 마지막 좌표를 그리기 직전에 확인한다. */
    private static final class BoundedOutput extends Graphics2DOutput {

        private final Deadline deadline;


        BoundedOutput(Graphics2D graphics, Deadline deadline) {
            super(graphics);
            this.deadline = deadline;
        }


        @Override
        public Output createChild() {
            deadline.check();
            return new BoundedOutput((Graphics2D)graphics().create(), deadline);
        }


        @Override
        public void fillShape(Shape shape) {
            check(shape);
            super.fillShape(shape);
        }


        @Override
        public void drawShape(Shape shape) {
            check(shape);
            super.drawShape(shape);
        }


        /** 라이브러리가 문서의 보이는 자리를 자를 때만 온다. 네모가 아닌 도형으로 자르면 {@code Area} 계산이 들어간다. */
        @Override
        public void applyClip(Shape shape) {
            require(shape instanceof Rectangle2D);
            check(shape);
            super.applyClip(shape);
        }


        /** 점선은 간격이 짧을수록 획 수가 끝없이 늘어난다. */
        @Override
        public void setStroke(Stroke stroke) {
            AffineTransform transform = transform();
            double scale = Math.abs(transform.getScaleX()) + Math.abs(transform.getShearX()) + Math.abs(transform.getScaleY())
                + Math.abs(transform.getShearY());
            require(stroke instanceof BasicStroke line && line.getDashArray() == null && line.getLineWidth() * scale <= MAX_COORDINATE);
            super.setStroke(stroke);
        }


        private void check(Shape shape) {
            deadline.check();
            double[] points = new double[6];
            for (PathIterator path = shape.getPathIterator(transform()); !path.isDone(); path.next()) {
                int used = switch (path.currentSegment(points)) {
                    case PathIterator.SEG_CLOSE -> 0;
                    case PathIterator.SEG_QUADTO -> 4;
                    case PathIterator.SEG_CUBICTO -> 6;
                    default -> 2;
                };
                for (int i = 0; i < used; i++) {
                    require(Math.abs(points[i]) <= MAX_COORDINATE);
                }
            }
        }
    }
}
