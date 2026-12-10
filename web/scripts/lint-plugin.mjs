// 코드 규칙: rule-55, rule-59. oxlint 가 JS 플러그인으로 읽는 이 저장소의 규칙이다.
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
// 변수는 원본처럼 선언에서 준 값만 따라가고, `let` 은 다시 대입하지 않을 때만 따라간다.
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

/** 값의 앞부분을 코드만 보고 알 수 있으면 그 문자열을 낸다. */
function staticPrefix(node, sourceCode) {
  if (node.type === "Literal" && typeof node.value === "string")
    return node.value;
  if (node.type === "TemplateLiteral")
    return node.quasis[0].value.cooked ?? node.quasis[0].value.raw;
  if (node.type === "BinaryExpression" && node.operator === "+")
    return staticPrefix(node.left, sourceCode);
  if (node.type === "Identifier") {
    let scope = sourceCode.getScope(node);
    while (scope && !scope.set.has(node.name)) scope = scope.upper;
    const variable = scope?.set.get(node.name);
    const definition = variable?.defs.at(-1);
    if (definition?.type !== "Variable" || !definition.node.init) return null;
    const { kind } = definition.parent;
    // 선언의 초기값 말고 다시 대입하는 곳이 있으면 값을 코드만 보고 알 수 없다.
    const reassigned = variable.references.some(
      (reference) => reference.isWrite() && !reference.init,
    );
    if (kind === "var" || (kind === "let" && reassigned)) return null;
    return staticPrefix(definition.node.init, sourceCode);
  }
  return null;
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
// 원본처럼 `React.x` 꼴의 식, react 패키지에서 꺼낸 이름, 클래스 컴포넌트의 생명주기 메서드를 본다.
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
const COMPONENT_BASE = /^(?:React\.)?(?:Pure)?Component$/;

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

function keyName(key) {
  if (key.type === "Identifier") return key.name;
  if (key.type === "Literal") return String(key.value);
  return null;
}

const noDeprecatedReactRule = {
  create(context) {
    const { sourceCode } = context;
    function check(node, name) {
      if (name && Object.hasOwn(DEPRECATED_REACT, name))
        context.report({ node, message: deprecatedMessage(name) });
    }
    function checkClass(node) {
      if (!node.superClass) return;
      if (!COMPONENT_BASE.test(sourceCode.getText(node.superClass))) return;
      for (const member of node.body.body) {
        if (
          member.type !== "MethodDefinition" &&
          member.type !== "PropertyDefinition"
        )
          continue;
        const name = member.computed ? null : keyName(member.key);
        if (DEPRECATED_LIFECYCLES.has(name))
          context.report({
            node: member.key,
            message: deprecatedMessage(name),
          });
      }
    }
    return {
      MemberExpression(node) {
        check(node, sourceCode.getText(node));
      },
      ImportDeclaration(node) {
        const owner = REACT_MODULES[node.source.value];
        if (!owner) return;
        for (const specifier of node.specifiers) {
          if (specifier.type !== "ImportSpecifier") continue;
          check(specifier, `${owner}.${keyName(specifier.imported)}`);
        }
      },
      VariableDeclarator(node) {
        const owner = reactModule(node.init);
        if (!owner || node.id.type !== "ObjectPattern") return;
        for (const property of node.id.properties) {
          if (property.type !== "Property" || property.computed) continue;
          check(property, `${owner}.${keyName(property.key)}`);
        }
      },
      ClassDeclaration: checkClass,
      ClassExpression: checkClass,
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
  },
};

export default plugin;
