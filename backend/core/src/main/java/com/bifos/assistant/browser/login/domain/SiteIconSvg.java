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
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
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
    /** 도형을 합치는 계산은 길이의 제곱으로 느려지고 중간에 멈출 수 없다. */
    private static final int MAX_CLIP_CHARS = 2_048;
    /** 그릴 자리의 픽셀 좌표 상한이다. 곡선을 나누는 횟수가 좌표 크기를 따라 늘어난다. */
    private static final double MAX_COORDINATE = 10_000;
    private static final long MAX_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final Set<String> SHAPES = Set.of("path", "rect", "circle", "ellipse", "line", "polyline", "polygon");
    private static final Set<String> STRUCTURE = Set.of("g", "defs", "use", "lineargradient", "radialgradient", "stop", "clippath", "style",
        "title", "desc", "metadata");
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
    static Optional<BufferedImage> draw(byte[] body, int side) {
        var deadline = new Deadline(System.nanoTime() + MAX_NANOS);
        try {
            check(body, deadline);
            // 훑을 때와 같은 해석기로 같은 바이트를 다시 읽어, 확인한 내용과 그리는 내용이 갈리지 않는다.
            SVGDocument document = new SVGLoader().load(() -> reader(body), null, LoaderContext.builder()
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
        } catch (XMLStreamException | RuntimeException invalid) {
            return Optional.empty();
        }
    }


    private static XMLEventReader reader(byte[] body) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        return factory.createXMLEventReader(new ByteArrayInputStream(body));
    }


    private static void check(byte[] body, Deadline deadline) throws XMLStreamException {
        // 그리기 도구가 흔히 남기는 DOCTYPE 은 받되 해석기가 풀지 않는다. 엔티티를 선언한 문서는 쓰는지 보지 않고 버린다.
        require(!new String(body, StandardCharsets.ISO_8859_1).contains("<!ENTITY"));
        XMLEventReader events = reader(body);
        int elements = 0;
        int depth = 0;
        int foreign = 0;
        int clip = 0;
        int clipChars = 0;
        var style = new StringBuilder();
        boolean inStyle = false;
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
                require(!inStyle && (clip == 0 || SHAPES.contains(tag)));
                int chars = checkAttributes(element);
                if (clip > 0 || "clippath".equals(tag)) {
                    clip++;
                    clipChars += chars;
                    require(clipChars <= MAX_CLIP_CHARS);
                }
                inStyle = "style".equals(tag);
            } else if (event.isEndElement()) {
                depth--;
                if (foreign > 0) {
                    foreign--;
                    continue;
                }
                clip = Math.max(0, clip - 1);
                inStyle = false;
            } else if (inStyle && event.isCharacters()) {
                style.append(event.asCharacters().getData());
            }
        }
        checkStyle(style.toString());
    }


    private static int checkAttributes(StartElement element) {
        int chars = 0;
        for (var attributes = element.getAttributes(); attributes.hasNext();) {
            Attribute attribute = attributes.next();
            String name = attribute.getName().getLocalPart().toLowerCase(Locale.ROOT);
            String value = attribute.getValue();
            chars += value.length();
            require(!"vector-effect".equals(name) && (!"href".equals(name) || value.strip().startsWith("#")));
            checkAddresses(value.toLowerCase(Locale.ROOT));
            if ("style".equals(name)) {
                checkStyle(value);
            }
        }
        return chars;
    }


    /** {@code @import} 와 글꼴 선언, 낱말을 감추는 이스케이프, 획 모양을 미리 계산하는 선언을 받지 않는다. */
    private static void checkStyle(String style) {
        String lower = style.toLowerCase(Locale.ROOT);
        require(lower.indexOf('@') < 0 && lower.indexOf('\\') < 0 && !lower.contains("vector-effect"));
        checkAddresses(lower);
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


    private record Deadline(long nanos) {

        void check() {
            require(System.nanoTime() - nanos < 0 && !Thread.currentThread().isInterrupted());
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


        @Override
        public void applyClip(Shape shape) {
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
