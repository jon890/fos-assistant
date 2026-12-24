// 코드 규칙: rule-55, rule-56, rule-59, rule-60. oxlint 가 JS 플러그인으로 읽는 이 저장소의 규칙이다.
// oxlint 에 없는 규칙만 둔다. 설정은 저장소 root 의 oxlint.config.ts 가 갖고, 잡아야 할 위반은 web/test/node/lint-rules.test.ts 가 지킨다.
import { workspaceImportRule } from "./workspace-import-rule.mjs";

// ESLint 의 no-restricted-syntax 와 같은 옵션을 받는다. oxlint 는 이 규칙을 기본 제공하지 않는다.
// 옵션 하나는 `{ selector, message }` 이고 selector 는 ESLint 와 같은 esquery 문법이다.
const restrictedSyntaxRule = {
  meta: {
    schema: {
      type: "array",
      items: {
        type: "object",
        properties: {
          selector: { type: "string" },
          message: { type: "string" },
        },
        required: ["selector", "message"],
        additionalProperties: false,
      },
    },
  },
  create(context) {
    const handlers = {};
    for (const { selector, message } of context.options) {
      handlers[selector] = (node) => context.report({ node, message });
    }
    return handlers;
  },
};

// Next.js 의 ESLint 규칙 no-location-assign-relative-destination 을 옮긴 것이다(MIT, @next/eslint-plugin-next 16.4.6).
// oxlint 에 없고, 원래 플러그인을 불러오면 쓰지 않는 ESLint 가 peer 의존으로 함께 설치되어 옮겨 둔다.
// 변수 값은 const 와 다시 대입하지 않는 let 의 초기값만 따라간다(fixedDeclarator).
// 원본은 다시 대입한 변수의 마지막 대입도 따라가지만 실행 순서를 보지 않아 실행되지 않는 대입으로도 경고했다.
// 그래서 다시 대입하는 변수에는 경고하지 않는다.
const ABSOLUTE_URL = /^(?:[a-z][\d+.a-z-]*:|\/\/)/i;
const LOCATION_OWNERS = new Set(["window", "globalThis", "document", "self"]);

function isNamedMember(node, name) {
  if (node.type !== "MemberExpression") return false;
  return node.computed
    ? node.property.type === "Literal" && node.property.value === name
    : node.property.type === "Identifier" && node.property.name === name;
}

/** `location`, `window.location` 같은 식에서 맨 앞 전역 이름을 낸다. */
function locationRoot(node) {
  if (node.type === "Identifier" && node.name === "location") return node;
  if (
    isNamedMember(node, "location") &&
    node.object.type === "Identifier" &&
    LOCATION_OWNERS.has(node.object.name)
  )
    return node.object;
  return null;
}

/** 지역 변수로 가리지 않은 전역 이름인지 본다. */
function isGlobal(sourceCode, identifier) {
  const variable = sourceCode.scopeManager.scopes[0].set.get(identifier.name);
  if (!variable || variable.defs.length > 0) return false;
  return variable.references.some(
    (reference) => reference.identifier === identifier,
  );
}

/**
 * 값의 앞부분을 코드만 보고 알 수 있으면 그 문자열을 낸다.
 * seen 은 이미 따라간 선언이다. 선언끼리 서로를 가리키면 멈춘다.
 */
function staticPrefix(node, sourceCode, seen = new Set()) {
  if (node.type === "Literal" && typeof node.value === "string")
    return node.value;
  if (node.type === "TemplateLiteral")
    return node.quasis[0].value.cooked ?? node.quasis[0].value.raw;
  if (node.type === "BinaryExpression" && node.operator === "+")
    return staticPrefix(node.left, sourceCode, seen);
  if (node.type === "Identifier") {
    const declarator = fixedDeclarator(node, sourceCode);
    if (!declarator || seen.has(declarator)) return null;
    seen.add(declarator);
    return staticPrefix(declarator.init, sourceCode, seen);
  }
  return null;
}

/**
 * 변수 identifier 의 값이 선언의 초기값으로 정해져 있으면 그 선언을 낸다.
 * `const` 와 선언 밖에서 한 번도 대입하지 않는 `let` 만 해당한다. 다른 함수 안의 대입도 대입으로 센다.
 * 다시 대입하는 `let` 은 실행 순서를 따져야 값을 알 수 있어 따라가지 않고 경고하지 않는다.
 */
function fixedDeclarator(identifier, sourceCode) {
  let scope = sourceCode.getScope(identifier);
  while (scope && !scope.set.has(identifier.name)) scope = scope.upper;
  const variable = scope?.set.get(identifier.name);
  const definition = variable?.defs.at(-1);
  if (definition?.type !== "Variable" || !definition.node.init) return null;
  if (definition.parent.kind === "var") return null;
  const reassigned = variable.references.some(
    (reference) => reference.isWrite() && !reference.init,
  );
  return reassigned ? null : definition.node;
}

const locationAssignRule = {
  create(context) {
    const { sourceCode } = context;
    function check(node, target, value, expression) {
      const root = locationRoot(target);
      if (!root || !isGlobal(sourceCode, root)) return;
      const prefix = staticPrefix(value, sourceCode);
      if (prefix === null || ABSOLUTE_URL.test(prefix)) return;
      context.report({
        node,
        message: `앱 안의 화면으로 갈 때 \`${expression}\` 를 쓰지 않는다. 렌더 중에는 \`redirect()\`, 이벤트 처리에서는 \`useRouter().push()\` 를 쓴다.`,
      });
    }
    return {
      CallExpression(node) {
        if (
          !isNamedMember(node.callee, "assign") ||
          node.arguments.length === 0
        )
          return;
        const [first] = node.arguments;
        if (first.type === "SpreadElement") return;
        check(
          node,
          node.callee.object,
          first,
          `${sourceCode.getText(node.callee)}()`,
        );
      },
      AssignmentExpression(node) {
        if (!isNamedMember(node.left, "href")) return;
        check(
          node,
          node.left.object,
          node.right,
          sourceCode.getText(node.left),
        );
      },
    };
  },
};

// eslint-plugin-react 의 react/no-deprecated 를 옮긴 것이다(MIT, eslint-plugin-react 7.37.5).
// oxlint 에 없다. React 19 에서 지웠거나 쓰지 않게 된 API 와 이름을 바꾼 클래스 생명주기 메서드를 막는다.
// 원본처럼 `React.x` 꼴의 식, react 패키지에서 꺼낸 이름, 클래스 컴포넌트와 createReactClass 의 생명주기 메서드를 본다.
// 부모 클래스와 식의 이름은 소스 글자가 아니라 AST 로 읽어 주석과 줄바꿈에 흔들리지 않는다.
const DEPRECATED_REACT = {
  "React.renderComponent": "React.render",
  "React.renderComponentToString": "React.renderToString",
  "React.renderComponentToStaticMarkup": "React.renderToStaticMarkup",
  "React.isValidComponent": "React.isValidElement",
  "React.PropTypes.component": "React.PropTypes.element",
  "React.PropTypes.renderable": "React.PropTypes.node",
  "React.isValidClass": null,
  "this.transferPropsTo": "펼침 연산자({...})",
  "React.addons.classSet": "classnames 패키지",
  "React.addons.cloneWithProps": "React.cloneElement",
  "React.render": "createRoot",
  "React.unmountComponentAtNode": "root.unmount",
  "React.findDOMNode": "ref",
  "React.renderToString": "ReactDOMServer.renderToString",
  "React.renderToStaticMarkup": "ReactDOMServer.renderToStaticMarkup",
  "React.addons.LinkedStateMixin": null,
  "ReactPerf.printDOM": "ReactPerf.printOperations",
  "Perf.printDOM": "Perf.printOperations",
  "ReactPerf.getMeasurementsSummaryMap": "ReactPerf.getWasted",
  "Perf.getMeasurementsSummaryMap": "Perf.getWasted",
  "React.createClass": "create-react-class 패키지",
  "React.addons.TestUtils": "ReactDOM.TestUtils",
  "React.PropTypes": "prop-types 패키지",
  "React.DOM": "react-dom-factories 패키지",
  "ReactDOM.render": "createRoot",
  "ReactDOM.hydrate": "hydrateRoot",
  "ReactDOM.unmountComponentAtNode": "root.unmount",
  "ReactDOMServer.renderToNodeStream": "renderToPipeableStream",
};
const DEPRECATED_LIFECYCLES = new Set([
  "componentWillMount",
  "componentWillReceiveProps",
  "componentWillUpdate",
]);
const REACT_MODULES = {
  react: "React",
  "react-addons-perf": "ReactPerf",
  "react-dom": "ReactDOM",
  "react-dom/server": "ReactDOMServer",
};
const COMPONENT_NAMES = new Set(["Component", "PureComponent"]);

function deprecatedMessage(name) {
  const replacement = name.startsWith("component")
    ? `UNSAFE_${name}`
    : DEPRECATED_REACT[name];
  return `\`${name}\` 는 React 가 더 쓰지 않는 API 다.${replacement ? ` \`${replacement}\` 를 쓴다.` : ""}`;
}

/** import 나 require 로 react 패키지를 가리키면 그 모듈 이름(React, ReactDOM 등)을 낸다. */
function reactModule(node) {
  if (node?.type === "Identifier")
    return Object.values(REACT_MODULES).includes(node.name) ? node.name : null;
  if (
    node?.type === "CallExpression" &&
    node.callee.type === "Identifier" &&
    node.callee.name === "require" &&
    node.arguments[0]?.type === "Literal"
  )
    return REACT_MODULES[node.arguments[0].value] ?? null;
  return null;
}

/** 속성 이름을 낸다. 원본처럼 `[name]` 은 변수 이름을 이름으로 본다. */
function keyName(key) {
  if (key.type === "Identifier") return key.name;
  if (key.type === "Literal") return String(key.value);
  return null;
}

/**
 * `React.PropTypes.component`, `this.transferPropsTo` 같은 식을 주석과 공백 없이 이름 배열로 낸다.
 * `React["PropTypes.component"]` 처럼 한 키에 점이 든 것은 여러 단계 접근과 헷갈리지 않게 키 그대로 한 칸에 둔다.
 */
function memberPath(node) {
  if (node.type === "Identifier") return [node.name];
  if (node.type === "ThisExpression") return ["this"];
  if (node.type !== "MemberExpression") return null;
  const object = memberPath(node.object);
  const property =
    node.computed && node.property.type !== "Literal"
      ? null
      : keyName(node.property);
  return object && property !== null ? [...object, property] : null;
}

/** 이름 배열을 DEPRECATED_REACT 의 키 꼴로 잇는다. 점이 든 칸이 있으면 어느 키와도 맞지 않게 null 을 낸다. */
function dottedName(names) {
  if (
    !names ||
    names.some((name) => typeof name !== "string" || name.includes("."))
  )
    return null;
  return names.join(".");
}

/** `Component`, `PureComponent`, `React.Component` 처럼 React 컴포넌트의 부모 클래스인지 본다. */
function isComponentBase(node) {
  const names = memberPath(node);
  if (!names) return false;
  if (names.length === 1) return COMPONENT_NAMES.has(names[0]);
  return (
    names.length === 2 && names[0] === "React" && COMPONENT_NAMES.has(names[1])
  );
}

/** `createReactClass({...})`, `React.createClass({...})` 에 준 객체인지 본다. */
function isCreateClassSpec(node) {
  const call = node.parent;
  if (call?.type !== "CallExpression" || call.arguments[0] !== node)
    return false;
  const callee = dottedName(memberPath(call.callee));
  return callee === "createReactClass" || callee === "React.createClass";
}

const noDeprecatedReactRule = {
  create(context) {
    function check(node, name) {
      if (name && Object.hasOwn(DEPRECATED_REACT, name))
        context.report({ node, message: deprecatedMessage(name) });
    }
    function checkLifecycles(members) {
      for (const member of members) {
        if (
          member.type !== "MethodDefinition" &&
          member.type !== "PropertyDefinition" &&
          member.type !== "Property"
        )
          continue;
        const name = keyName(member.key);
        if (DEPRECATED_LIFECYCLES.has(name))
          context.report({
            node: member.key,
            message: deprecatedMessage(name),
          });
      }
    }
    function checkClass(node) {
      if (node.superClass && isComponentBase(node.superClass))
        checkLifecycles(node.body.body);
    }
    return {
      MemberExpression(node) {
        check(node, dottedName(memberPath(node)));
      },
      ObjectExpression(node) {
        if (isCreateClassSpec(node)) checkLifecycles(node.properties);
      },
      ImportDeclaration(node) {
        const owner = REACT_MODULES[node.source.value];
        if (!owner) return;
        for (const specifier of node.specifiers) {
          if (specifier.type !== "ImportSpecifier") continue;
          check(specifier, dottedName([owner, keyName(specifier.imported)]));
        }
      },
      VariableDeclarator(node) {
        const owner = reactModule(node.init);
        if (!owner || node.id.type !== "ObjectPattern") return;
        for (const property of node.id.properties) {
          if (property.type !== "Property" || property.computed) continue;
          check(property, dottedName([owner, keyName(property.key)]));
        }
      },
      ClassDeclaration: checkClass,
      ClassExpression: checkClass,
    };
  },
};

// rule-56: 화면 코드가 문자열에 직접 적은 색을 막는다. Tailwind 의 흰색과 검은색 클래스도 토큰이 아니다.
const HEX_COLOR =
  /(?<![\w&/-])#(?:[\da-f]{8}|[\da-f]{6}|[\da-f]{3,4})(?![\w-])/i;
const FIXED_COLOR_CLASS =
  /(?<![\w-])(?:bg|text|border|ring|outline|fill|stroke|from|via|to|divide|decoration|caret|accent)-(?:white|black)(?![\w-])/;

const themeColorsRule = {
  create(context) {
    function check(node, text) {
      const found = HEX_COLOR.exec(text) ?? FIXED_COLOR_CLASS.exec(text);
      if (found)
        context.report({
          node,
          message: `색 \`${found[0]}\` 를 직접 적지 않고 테마 토큰을 쓴다. 토큰으로 바꿀 수 없으면 \`oxlint-disable-next-line fos/theme-colors -- 까닭\` 을 단다.`,
        });
    }
    return {
      Literal(node) {
        if (typeof node.value === "string") check(node, node.value);
      },
      TemplateElement(node) {
        check(node, node.value.cooked ?? node.value.raw);
      },
    };
  },
};

const plugin = {
  meta: { name: "fos" },
  rules: {
    "workspace-imports": workspaceImportRule,
    "no-restricted-syntax": restrictedSyntaxRule,
    "no-location-assign-relative-destination": locationAssignRule,
    "no-deprecated-react": noDeprecatedReactRule,
    "theme-colors": themeColorsRule,
  },
};

export default plugin;
