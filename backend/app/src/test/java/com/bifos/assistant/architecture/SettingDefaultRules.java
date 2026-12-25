package com.bifos.assistant.architecture;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;

/**
 * rule-24: 설정의 기본값은 {@code application.yml} 한 곳에만 둔다.
 *
 * <p>설정 타입의 {@code @DefaultValue}, 칸의 초기값, 생성자와 {@code this(...)}, 자기 타입을 만드는 static 메서드가 넣는 값,
 * {@code @Value("${이름:기본값}")} 을 찾는다. 칸에 넣는 값은 칸에서 나온 것과 {@code null}, 빈 {@code Map.of()} 만 허용한다. 조건식의 조건은 보지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SettingDefaultRules {

    private static final Pattern PLACEHOLDER_DEFAULT = Pattern.compile("\\$\\{[^{}]*:");
    private static final Pattern CONSTANT = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final String CONSTRUCTOR = "<init>";


    /** 위반 하나다. {@code owner} 는 기본값을 가진 타입의 이름이다. */
    record Violation(String owner, String detail) {
    }


    static List<Violation> violations(List<Path> sources) throws IOException {
        List<Violation> violations = new ArrayList<>();
        for (CompilationUnitTree unit : parse(sources)) {
            new Finder(unit, violations).scan(unit, null);
        }
        // record 의 칸은 필드와 생성자 인자로 두 번 나온다
        return violations.stream().distinct().toList();
    }


    private static List<CompilationUnitTree> parse(List<Path> sources) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        List<CompilationUnitTree> units = new ArrayList<>();
        try (var manager = compiler.getStandardFileManager(diagnostics, null, null)) {
            var task = (JavacTask)compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null,
                manager.getJavaFileObjectsFromPaths(sources));
            task.parse().forEach(units::add);
        }
        var errors = diagnostics.getDiagnostics().stream().filter(item -> item.getKind() == Diagnostic.Kind.ERROR).toList();
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Java 소스를 해석하지 못했다: " + errors);
        }
        return units;
    }


    /** 전체 이름으로 적었거나, 그 타입이나 그 패키지를 import 하고 짧은 이름으로 적은 annotation 인가. */
    private static boolean imported(CompilationUnitTree unit, AnnotationTree annotation, String qualified) {
        String name = annotation.getAnnotationType().toString();
        int dot = qualified.lastIndexOf('.');
        return name.equals(qualified) || name.equals(qualified.substring(dot + 1)) && unit.getImports().stream()
            .map(item -> item.getQualifiedIdentifier().toString())
            .anyMatch(item -> item.equals(qualified) || item.equals(qualified.substring(0, dot) + ".*"));
    }


    @RequiredArgsConstructor
    private static final class Finder extends TreeScanner<Void, Void> {

        private final CompilationUnitTree unit;
        private final List<Violation> violations;
        private String owner = "";
        private boolean settings;


        @Override
        public Void visitClass(ClassTree declaration, Void unused) {
            String outerOwner = owner;
            boolean outerSettings = settings;
            owner = declaration.getSimpleName().toString();
            // 설정 타입 안에 중첩한 값도 같은 설정이다. 중첩한 빈 선언은 설정이 아니다
            settings = (settings || annotated(declaration, "org.springframework.boot.context.properties.ConfigurationProperties"))
                && !annotated(declaration, "org.springframework.context.annotation.Configuration");
            if (settings) {
                checkSettings(declaration);
            }
            super.visitClass(declaration, unused);
            owner = outerOwner;
            settings = outerSettings;
            return null;
        }


        @Override
        public Void visitVariable(VariableTree variable, Void unused) {
            for (AnnotationTree annotation : variable.getModifiers().getAnnotations()) {
                if (imported(unit, annotation, "org.springframework.boot.context.properties.bind.DefaultValue")
                    || imported(unit, annotation, "org.springframework.beans.factory.annotation.Value")
                        && PLACEHOLDER_DEFAULT.matcher(annotation.getArguments().toString()).find()) {
                    add(variable.getName() + " " + annotation);
                }
            }
            return super.visitVariable(variable, unused);
        }


        private void checkSettings(ClassTree declaration) {
            Set<String> fields = new HashSet<>();
            Map<String, MethodTree> helpers = new HashMap<>();
            for (Tree member : declaration.getMembers()) {
                if (member instanceof VariableTree field && !field.getModifiers().getFlags().contains(Modifier.STATIC)) {
                    fields.add(field.getName().toString());
                    if (field.getInitializer() != null) {
                        add(field.getName() + " = " + field.getInitializer());
                    }
                }
                if (member instanceof MethodTree method && method.getModifiers().getFlags().contains(Modifier.STATIC)) {
                    helpers.put(method.getName().toString(), method);
                }
            }
            for (Tree member : declaration.getMembers()) {
                if (member instanceof MethodTree method && method.getName().contentEquals(CONSTRUCTOR)) {
                    checkConstructor(method, fields, helpers);
                }
                if (member instanceof MethodTree method && helpers.containsValue(method) && method.getReturnType() != null
                    && method.getReturnType().toString().equals(owner)) {
                    var values = new Values(method, Set.of(), helpers);
                    values.returned().stream().filter(values::bringsDefault).forEach(value -> add(method.getName() + "() = " + value));
                }
            }
        }


        private void checkConstructor(MethodTree constructor, Set<String> fields, Map<String, MethodTree> helpers) {
            var values = new Values(constructor, fields, helpers);
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitAssignment(AssignmentTree assignment, Void unused) {
                    String target = assignment.getVariable().toString().replaceFirst("^this\\.", "");
                    if (fields.contains(target) && values.bringsDefault(assignment.getExpression())) {
                        add(target + " = " + assignment.getExpression());
                    }
                    return super.visitAssignment(assignment, unused);
                }


                @Override
                public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                    if (call.getMethodSelect().toString().equals("this")) {
                        call.getArguments().stream().filter(values::bringsDefault).forEach(value -> add("this(... " + value + " ...)"));
                    }
                    return super.visitMethodInvocation(call, unused);
                }
            }.scan(constructor.getBody(), null);
        }


        private boolean annotated(ClassTree declaration, String qualified) {
            return declaration.getModifiers().getAnnotations().stream()
                .anyMatch(annotation -> imported(unit, annotation, qualified));
        }


        private void add(String detail) {
            violations.add(new Violation(owner, "rule-24: " + unit.getSourceFile().getName() + ": " + owner + ": " + detail
                + " 의 기본값을 application.yml 로 옮긴다"));
        }
    }

    /** 메서드 하나 안에서 어떤 식이 칸 밖의 값을 들여오는지 가린다. */
    private static final class Values {

        private final MethodTree method;
        private final Set<String> given;
        private final Map<String, MethodTree> helpers;
        private final Map<String, ExpressionTree> locals = new HashMap<>();


        Values(MethodTree method, Set<String> fields, Map<String, MethodTree> helpers) {
            this.method = method;
            this.helpers = helpers;
            given = new HashSet<>(fields);
            method.getParameters().forEach(parameter -> given.add(parameter.getName().toString()));
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitVariable(VariableTree variable, Void unused) {
                    if (variable.getInitializer() != null) {
                        locals.put(variable.getName().toString(), variable.getInitializer());
                    }
                    return super.visitVariable(variable, unused);
                }
            }.scan(method.getBody(), null);
        }


        List<ExpressionTree> returned() {
            List<ExpressionTree> values = new ArrayList<>();
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitReturn(ReturnTree tree, Void unused) {
                    if (tree.getExpression() != null) {
                        values.add(tree.getExpression());
                    }
                    return super.visitReturn(tree, unused);
                }


                @Override
                public Void visitLambdaExpression(LambdaExpressionTree lambda, Void unused) {
                    return null;
                }


                @Override
                public Void visitClass(ClassTree nested, Void unused) {
                    return null;
                }
            }.scan(method.getBody(), null);
            return values;
        }


        boolean bringsDefault(ExpressionTree value) {
            return switch (value) {
                case ParenthesizedTree wrapped -> bringsDefault(wrapped.getExpression());
                case ConditionalExpressionTree choice -> bringsDefault(choice.getTrueExpression()) || bringsDefault(choice.getFalseExpression());
                case LiteralTree literal -> literal.getValue() != null;
                case IdentifierTree name -> namedDefault(name.getName().toString());
                case MemberSelectTree select -> CONSTANT.matcher(select.getIdentifier()).matches() || bringsDefault(select.getExpression());
                case NewClassTree created -> created.getArguments().isEmpty() || created.getArguments().stream().anyMatch(this::bringsDefault);
                case MethodInvocationTree call -> callBringsDefault(call);
                // 비교와 논리식은 빠진 칸을 참이나 거짓으로 바꾼다. 그 밖의 식도 칸을 그대로 옮긴 것이 아니다
                default -> true;
            };
        }


        private boolean namedDefault(String name) {
            if (given.contains(name) || name.equals("this")) {
                return false;
            }
            return !locals.containsKey(name) || bringsDefault(locals.get(name));
        }


        private boolean callBringsDefault(MethodInvocationTree call) {
            // YAML 은 빈 맵을 값으로 남기지 못해 빠진 맵만 빈 맵으로 받는다
            if (call.toString().equals("Map.of()")) {
                return false;
            }
            if (call.getArguments().stream().anyMatch(this::bringsDefault)) {
                return true;
            }
            if (call.getMethodSelect() instanceof MemberSelectTree select) {
                boolean onType = Character.isUpperCase(select.getExpression().toString().charAt(0))
                    && !CONSTANT.matcher(select.getExpression().toString()).matches() && select.getExpression() instanceof IdentifierTree;
                return onType ? call.getArguments().isEmpty() : bringsDefault(select.getExpression());
            }
            MethodTree helper = helpers.get(call.getMethodSelect().toString());
            if (helper == null) {
                return call.getArguments().isEmpty();
            }
            if (helper == method) {
                return false;
            }
            var inside = new Values(helper, Set.of(), helpers);
            return inside.returned().stream().anyMatch(inside::bringsDefault);
        }
    }
}
