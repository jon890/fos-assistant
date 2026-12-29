"""dashboard-profile-api 가 기대는 Hermes 내부 지점이 그대로인지 본다.

선언은 `hermes_contract.py` 가 갖는다. 근거는 ADR-088 이 갖는다.

`PluginDeclarationTest` 는 Hermes 없이 늘 돈다. plugin 이 쓰는 Hermes 이름과 선언이 맞는지 본다.
`HermesSourceTest` 는 `HERMES_SOURCE` 에 Hermes 소스 디렉터리를 줄 때만 돈다.
그 소스를 import 하지 않고 구문만 읽는다. Hermes 의 의존성을 설치하지 않아도 된다.

```bash
# cwd: 저장소 root
# 계약의 판이나 지정한 tag 의 소스를 받아 확인한다
node scripts/checks/hermes/check-hermes-contract.ts
node scripts/checks/hermes/check-hermes-contract.ts v2026.10.1
```
"""

import __future__
import ast
import dataclasses
import enum
import hashlib
import json
import os
import pathlib
import re
import sqlite3
import sys
import typing
from contextlib import suppress
from types import SimpleNamespace
import unittest
from unittest.mock import MagicMock, patch
import warnings
import yaml

import shared_path  # noqa: F401
import hermes_contract as contract


PLUGIN_DIR = pathlib.Path(__file__).resolve().parents[2] / "plugins" / "dashboard-profile-api"
SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"
ROUTE_METHODS = frozenset({"get", "post", "put", "delete", "patch"})
PATH_PARAM_RE = re.compile(r"\{[^}]*\}")


def _parse(path):
    # Hermes 소스의 잘못된 escape 경고는 계약과 무관하다. 검사 출력에 섞지 않는다.
    with warnings.catch_warnings():
        warnings.simplefilter("ignore", SyntaxWarning)
        return ast.parse(pathlib.Path(path).read_text(encoding="utf-8"), filename=str(path))


def _plugin_trees():
    """plugin 디렉터리와 하위 폴더의 Python 파일을 모두 읽는다. 자기 테스트는 뺀다. 모듈을 나눠도 같은 검사가 돈다."""
    return {name: _parse(PLUGIN_DIR / name) for name in sorted(
        path.relative_to(PLUGIN_DIR).as_posix() for path in PLUGIN_DIR.rglob("*.py"))
        if not name.startswith("tests/")}


def _is_hermes(module):
    return module.split(".")[0] in contract.HERMES_PACKAGES


def _absolute_imports(tree):
    """plugin 의 절대 import 를 `(모듈, 가져온 이름, 지역 이름)` 으로 돌려준다. 상대 import 는 plugin 안의 것이라 뺀다."""
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                yield alias.name, None, alias.asname or alias.name.split(".")[0]
        elif isinstance(node, ast.ImportFrom) and node.level == 0 and node.module:
            for alias in node.names:
                yield node.module, alias.name, alias.asname or alias.name


def _plugin_uses(tree):
    """plugin 이 쓰는 Hermes 이름과, 그 이름을 부른 모양의 목록을 돌려준다.

    `from a import b as c` 에서 `b` 가 소문자로 시작하고 `c.x` 로 쓰면 `b` 는 모듈로 보고 `(a.b, x)` 를 쓴 것으로 센다.
    `import a.b as c` 는 `c.x` 를 `(a.b, x)` 로 센다. 속성을 쓰지 않으면 `(a.b, "*")` 로 남겨 선언에 없다고 실패한다.
    """
    attrs = {}
    for node in ast.walk(tree):
        if isinstance(node, ast.Attribute) and isinstance(node.value, ast.Name):
            attrs.setdefault(node.value.id, set()).add(node.attr)

    bound = {}
    for module, name, local in _absolute_imports(tree):
        if not _is_hermes(module):
            continue
        if name is None:
            for attr in attrs.get(local, ()) or ("*",):
                bound[(local, attr)] = (module, attr)
        elif name[0].islower() and local in attrs:
            for attr in attrs[local]:
                bound[(local, attr)] = ("%s.%s" % (module, name), attr)
        else:
            bound[(local, None)] = (module, name)

    calls = {}
    for node in ast.walk(tree):
        if not isinstance(node, ast.Call):
            continue
        func = node.func
        if isinstance(func, ast.Name):
            key = bound.get((func.id, None))
        elif isinstance(func, ast.Attribute) and isinstance(func.value, ast.Name):
            key = bound.get((func.value.id, func.attr))
        else:
            key = None
        if key is not None:
            calls.setdefault(key, set()).add(
                (len(node.args), frozenset(keyword.arg for keyword in node.keywords)))
    return set(bound.values()), calls, attrs


def _provider_methods(tree):
    """`DashboardAuthProvider` 를 상속한 class 의 메서드와 키워드 인자를 읽는다. async 메서드는 이름 앞에 `async ` 를 붙인다."""
    for node in ast.walk(tree):
        if (isinstance(node, ast.ClassDef)
                and any(isinstance(base, ast.Name) and base.id == "DashboardAuthProvider" for base in node.bases)):
            return {("async " if isinstance(item, ast.AsyncFunctionDef) else "") + item.name:
                    tuple(arg.arg for arg in item.args.kwonlyargs)
                    for item in node.body
                    if isinstance(item, (ast.FunctionDef, ast.AsyncFunctionDef)) and not item.name.startswith("_")}
    return None


def _module_constant(tree, name):
    for node in tree.body:
        if (isinstance(node, ast.Assign) and len(node.targets) == 1
                and isinstance(node.targets[0], ast.Name) and node.targets[0].id == name):
            return ast.literal_eval(node.value)
    raise AssertionError("plugin 에 %s 가 없다" % name)


def _ctx_hermes_uses(path):
    """fos-ctx 파일 하나가 import 하는 Hermes `(모듈, 이름)`, 옮긴 모듈의 `(새 이름, 옛 이름)`, 읽지 못한 자리를 돌려준다."""
    tree = _parse(path)
    own = {item.stem for item in path.parent.glob("*.py")}
    outside = set(sys.stdlib_module_names) | contract.THIRD_PARTY_PACKAGES | {"httpx"} | own
    used, moved, unread = set(), set(), []

    def literal(call):
        """`import_module` 이나 `moved_module` 호출이 부르는 모듈 이름이다."""
        func = call.func
        called = func.attr if isinstance(func, ast.Attribute) else getattr(func, "id", None)
        if called not in ("import_module", "moved_module"):
            return None
        names = [arg.value for arg in call.args if isinstance(arg, ast.Constant) and isinstance(arg.value, str)]
        if len(names) != len(call.args) or len(names) != (2 if called == "moved_module" else 1):
            unread.append("%s:%d" % (path.name, call.lineno))
            return None
        if called == "moved_module":
            moved.add((names[0], names[1]))
        return names[0]

    for node in ast.walk(tree):
        if isinstance(node, ast.ImportFrom) and node.level == 0 and node.module.split(".")[0] not in outside:
            used |= {(node.module, alias.name) for alias in node.names}
        elif isinstance(node, ast.Import):
            unread += ["%s:%d" % (path.name, node.lineno) for alias in node.names
                       if alias.name.split(".")[0] not in outside]

    # 모듈 객체로 받은 것은 같은 함수에서 그 변수의 속성으로 쓴 이름을 센다.
    for function in [node for node in ast.walk(tree) if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef))]:
        bound = {}
        for node in ast.walk(function):
            if isinstance(node, ast.Assign) and isinstance(node.value, ast.Call):
                module = literal(node.value)
                if module is not None:
                    bound[node.targets[0].id] = module
        found = set()
        for node in ast.walk(function):
            if isinstance(node, ast.Attribute) and isinstance(node.value, ast.Name) and node.value.id in bound:
                used.add((bound[node.value.id], node.attr))
                found.add(node.value.id)
        unread += ["%s:%s 의 %s" % (path.name, function.name, name) for name in set(bound) - found]
    return used, moved, unread


class FosCtxImportTest(unittest.TestCase):
    """fos-ctx 가 import 하는 Hermes 이름과 선언이 서로 맞는지 본다."""

    @classmethod
    def setUpClass(cls):
        cls.used, cls.moved, cls.unread = set(), set(), []
        for path in sorted((PLUGIN_DIR.parent / "fos-ctx").glob("*.py")):
            # `moved_modules.py` 는 받은 이름을 그대로 import 한다. 이름은 부르는 쪽에서 읽는다.
            if path.name == "moved_modules.py":
                continue
            used, moved, unread = _ctx_hermes_uses(path)
            cls.used |= used
            cls.moved |= moved
            cls.unread += unread

    def test_pinned_commits_are_full_hashes(self):
        """고정한 소스 커밋은 옮겨 적다 글자가 빠지지 않은 40자 값이다"""
        for commit in (contract.HERMES_COMMIT, contract.PROVIDER_PLUGIN_COMMIT):
            self.assertRegex(commit, r"\A[0-9a-f]{40}\Z")

    def test_imports_match_declaration(self):
        """fos-ctx 가 import 하는 Hermes 모듈과 이름이 선언과 같은지 본다."""
        declared = {(module, name) for module, names in contract.FOS_CTX_IMPORTS.items() for name in names}
        self.assertEqual([], self.unread, "이름을 읽을 수 없는 import 다. 문자열을 그대로 적는다")
        self.assertEqual(sorted(declared), sorted(self.used), "hermes_contract.FOS_CTX_IMPORTS 를 코드에 맞춘다")

    def test_moved_names_match_declaration(self):
        """옮긴 모듈을 부르는 새 이름과 옛 이름의 짝이 선언과 같은지 본다."""
        self.assertEqual(sorted(contract.FOS_CTX_MOVED.items()), sorted(self.moved),
                         "hermes_contract.FOS_CTX_MOVED 를 코드에 맞춘다")


class PluginDeclarationTest(unittest.TestCase):
    """plugin 이 쓰는 Hermes 지점과 선언이 서로 맞는지 본다. Hermes 를 올릴 때 확인할 목록이 빠지지 않게 한다."""

    @classmethod
    def setUpClass(cls):
        cls.trees = _plugin_trees()
        cls.used = set()
        cls.calls = {}
        cls.attrs = {}
        for tree in cls.trees.values():
            used, calls, attrs = _plugin_uses(tree)
            cls.used |= used
            for key, shapes in calls.items():
                cls.calls.setdefault(key, set()).update(shapes)
            for name, values in attrs.items():
                cls.attrs.setdefault(name, set()).update(values)

    def test_imports_are_known(self):
        known = set(sys.stdlib_module_names) | contract.HERMES_PACKAGES | contract.THIRD_PARTY_PACKAGES
        found = {module.split(".")[0] for tree in self.trees.values() for module, _, _ in _absolute_imports(tree)}
        self.assertEqual(set(), found - known, "Hermes 의 다른 패키지면 HERMES_PACKAGES 에 더하고 지점을 선언한다")

    def test_context_methods_are_declared(self):
        declared = {name.split(".")[1] for module, name in contract.SYMBOLS if name.startswith("PluginContext.")}
        self.assertEqual(set(), self.attrs.get("ctx", set()) - declared)

    def test_every_hermes_name_is_declared(self):
        missing = sorted(self.used - set(contract.SYMBOLS))
        self.assertEqual([], missing, "plugin 이 쓰는 Hermes 이름을 hermes_contract.SYMBOLS 에 더한다")

    def test_every_declared_name_is_used(self):
        stale = []
        for module, name in contract.SYMBOLS:
            if "." in name:
                # class 안의 메서드다. plugin 은 Hermes 가 넘긴 객체로 부른다.
                if not any(name.split(".")[1] in values for values in self.attrs.values()):
                    stale.append((module, name))
            elif (module, name) not in self.used:
                stale.append((module, name))
        self.assertEqual([], stale, "plugin 이 더는 쓰지 않는 이름은 선언에서 뺀다")

    def test_calls_match_declared_shape(self):
        for key, shapes in sorted(self.calls.items()):
            declared = contract.SYMBOLS[key]
            with self.subTest(symbol=key):
                self.assertIsInstance(declared, contract.Call, "부르는 이름은 Call 로 선언한다")
                self.assertEqual({(declared.positional, frozenset(declared.keywords))}, shapes)

    def test_provider_methods_match_declaration(self):
        found = [_provider_methods(tree) for tree in self.trees.values()]
        found = [methods for methods in found if methods is not None]
        self.assertEqual([contract.PROVIDER_METHODS], found)

    def test_wrapped_routes_are_declared(self):
        routes = set()
        for tree in self.trees.values():
            for node in tree.body:
                if (isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name)
                        and node.targets[0].id == "ALLOWED_ROUTES"):
                    routes |= {(method, path) for path, method in ast.literal_eval(node.value)}
        self.assertTrue(routes, "ALLOWED_ROUTES 를 찾지 못했다")
        self.assertEqual(set(), routes - contract.HERMES_ROUTES)

    def test_unattended_approval_key_matches_contract(self):
        tree = _parse(PLUGIN_DIR / "sandbox_approvals.py")
        self.assertEqual(contract.UNATTENDED_APPROVAL["mode_key"][2], _module_constant(tree, "UNATTENDED_APPROVAL_KEY"))
        self.assertEqual(contract.SANDBOX_APPROVAL["mode"][2], _module_constant(tree, "APPROVAL_MODE_KEY"))

    def test_stdout_quiet_loggers_match_contract(self):
        tree = _parse(PLUGIN_DIR.parent / "fos-ctx" / "stdout_log.py")
        declared = set(contract.STDOUT_LOG_QUIET_SOURCES) | set(contract.STDOUT_LOG_QUIET_PREVIOUS)
        self.assertEqual(declared, set(_module_constant(tree, "QUIET_INFO_LOGGERS")))

    def test_generic_tool_error_type_matches_contract(self):
        tree = _parse(PLUGIN_DIR.parent / "fos-ctx" / "run_trace.py")
        self.assertEqual(contract.TOOL_RESULT_ERROR_TYPE[2], _module_constant(tree, "GENERIC_ERROR_TYPE"))

    def test_session_db_file_matches(self):
        values = {_module_constant(tree, "SESSION_DB_FILE") for tree in self.trees.values()
                  if any(isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name)
                         and node.targets[0].id == "SESSION_DB_FILE" for node in tree.body)}
        self.assertEqual({contract.SESSION_DB_FILE}, values)

    def test_session_files_dir_matches(self):
        values = {_module_constant(tree, "SESSIONS_DIR") for tree in self.trees.values()
                  if any(isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name)
                         and node.targets[0].id == "SESSIONS_DIR" for node in tree.body)}
        self.assertEqual({contract.SESSION_FILES_DIR[0]}, values)


def _is_type_checking(node):
    test = node.test
    return ((isinstance(test, ast.Name) and test.id == "TYPE_CHECKING")
            or (isinstance(test, ast.Attribute) and test.attr == "TYPE_CHECKING"))


def _top_statements(body):
    """모듈이나 class 머리의 문장을 돌려준다. `if`, `try` 안은 들어가고 함수 안은 들어가지 않는다.

    `if TYPE_CHECKING:` 안은 실행 때 없는 이름이라 들어가지 않는다.
    """
    for node in body:
        yield node
        if isinstance(node, ast.If) and _is_type_checking(node):
            yield from _top_statements(node.orelse)
        elif isinstance(node, (ast.If, ast.Try)):
            for part in (node.body, node.orelse, getattr(node, "finalbody", []),
                         *[handler.body for handler in getattr(node, "handlers", [])]):
                yield from _top_statements(part)


def _defined_names(node):
    if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef, ast.ClassDef)):
        return {node.name}
    if isinstance(node, ast.Assign):
        return {target.id for target in node.targets if isinstance(target, ast.Name)}
    if isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name):
        return {node.target.id}
    return set()


def _params(func, method):
    """위치 인자와, 그중 키워드로도 줄 수 있는 인자를 돌려준다. 메서드는 첫 인자(self)를 뺀다."""
    args = func.args
    posonly = list(args.posonlyargs)
    regular = list(args.args)
    if method:
        if posonly:
            posonly = posonly[1:]
        elif regular:
            regular = regular[1:]
    return posonly + regular, regular, args


def _accepts(func, call, method=False):
    """Hermes 함수가 plugin 의 호출 모양을 받는지 본다. 받지 못하면 까닭을 돌려준다."""
    positional, regular, args = _params(func, method)
    if call.is_async != isinstance(func, ast.AsyncFunctionDef):
        return "async 여부가 다르다"
    if call.exact and (len(positional) != call.positional or args.kwonlyargs or args.vararg or args.kwarg):
        return "바꿔 끼우는 함수의 인자가 위치 인자 %d 개가 아니다" % call.positional
    if call.positional > len(positional) and args.vararg is None:
        return "위치 인자 %d 개를 받지 못한다" % call.positional
    keyword_names = {arg.arg for arg in regular[max(0, call.positional - (len(positional) - len(regular))):]}
    keyword_names |= {arg.arg for arg in args.kwonlyargs}
    for keyword in call.keywords:
        if keyword not in keyword_names and args.kwarg is None:
            return "키워드 인자 %s 를 받지 못한다" % keyword
    required = positional[:len(positional) - len(args.defaults)] if args.defaults else positional
    for arg in required[call.positional:]:
        if arg.arg not in call.keywords:
            return "필수 인자 %s 를 주지 않는다" % arg.arg
    for arg, default in zip(args.kwonlyargs, args.kw_defaults):
        if default is None and arg.arg not in call.keywords:
            return "필수 키워드 인자 %s 를 주지 않는다" % arg.arg
    return None


class HermesSourceTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 Hermes 소스에서 선언한 지점이 그대로인지 본다.

    `HERMES_CONTRACT_REQUIRED` 가 있으면 소스가 없을 때 건너뛰지 않고 실패한다. 확인 스크립트가 이 값을 준다.
    """

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 Hermes 소스 계약을 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()
        if not (cls.root / "hermes_cli").is_dir():
            raise AssertionError("%s 에 hermes_cli 가 없다. Hermes 소스 디렉터리를 준다" % cls.root)
        cls.trees = {}

    def tree(self, path):
        path = pathlib.Path(path)
        if path not in self.trees:
            self.trees[path] = _parse(path)
        return self.trees[path]

    def test_reload_plugins_refusal_text_for_unserved_profile(self):
        """gateway 가 받지 않은 profile 의 plugin 다시 읽기를 거절하는 글이 대시보드 plugin 이 다시 묻는 기준 글과 같은지 본다."""
        file, function, text = contract.RELOAD_NOT_SERVED
        verb = next(node for node in ast.walk(self.tree(self.root / file))
                    if isinstance(node, ast.FunctionDef) and node.name == function)
        errors = {value.value for node in ast.walk(verb) if isinstance(node, ast.Dict)
                  for key, value in zip(node.keys, node.values)
                  if isinstance(key, ast.Constant) and key.value == "error" and isinstance(value, ast.Constant)}
        self.assertIn(text, errors, "reload-plugins 의 받지 않은 profile 거절 글이 바뀌었다. 대시보드 plugin 의 다시 묻기를 고친다")

    def test_mcp_sdk_pin(self):
        """Hermes 가 고정한 mcp SDK 가 테스트가 쓰는 버전과 같은지 본다. 다르면 새 버전으로 원고 본문 표식 검사를 다시 돌린다."""
        text = (self.root / "pyproject.toml").read_text(encoding="utf-8")
        self.assertEqual(set(re.findall(r'"mcp==([0-9.]+)"', text)), {contract.MCP_SDK_VERSION})

    def test_profile_name_taken_refusal(self):
        """이미 있는 이름의 만들기 거절 글과 거절 종류가 Control Plane 이 이름 중복을 알아보는 기준과 같은지 본다."""
        file, function, text = contract.PROFILE_NAME_TAKEN
        source = (self.root / file).read_text(encoding="utf-8")
        error = next(node for node in ast.walk(self.tree(self.root / file))
                     if isinstance(node, ast.FunctionDef) and node.name == function)
        self.assertIn(text, ast.get_source_segment(source, error),
                      "이미 있는 profile 이름의 거절 글이 바뀌었다. HttpHermesDashboardClient 의 NAME_TAKEN_DETAIL 을 고친다")
        file, name, refusal = contract.PROFILE_CREATE_REFUSALS
        refusals = next(node.value for node in self.tree(self.root / file).body
                        if isinstance(node, ast.AnnAssign) and node.target.id == name)
        self.assertIn(refusal, {item.id for item in refusals.elts},
                      "이미 있는 profile 이름이 400 으로 거절되지 않는다. HttpHermesDashboardClient 의 판정을 다시 본다")

    def test_provider_registration_check_points(self):
        """fos-ctx 가 provider 등록을 읽고 다시 훑는 함수의 모양과, 다시 훑기가 끝나는 시간이 그대로인지 본다."""
        for (file, name), shape in contract.PROVIDER_CHECK_CALLS.items():
            with self.subTest(name=name):
                body, *rest = [self.tree(self.root / file).body, *name.split(".")]
                if len(rest) == 2:
                    body = next(node for node in body if isinstance(node, ast.ClassDef) and node.name == rest[0]).body
                node = next(node for node in body if isinstance(node, ast.FunctionDef) and node.name == rest[-1])
                self.assertIsNone(_accepts(node, shape, method=len(rest) == 2))
                if shape.returns is not None:
                    self.assertEqual(shape.returns, ast.unparse(node.returns))
        tree = self.tree(self.root / "providers/__init__.py")
        source = next(node for node in tree.body
                      if isinstance(node, ast.FunctionDef) and node.name == "provider_source")
        returned = {node.value.value for node in ast.walk(source)
                    if isinstance(node, ast.Return) and isinstance(node.value, ast.Constant)}
        self.assertIn(contract.PROVIDER_CHECK_USER_SOURCE, returned)
        values = {node.targets[0].id: ast.literal_eval(node.value) for node in tree.body
                  if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name)
                  and node.targets[0].id in contract.PROVIDER_CHECK_WINDOW}
        tick, ttl = (values[name] for name in contract.PROVIDER_CHECK_WINDOW)
        check = _parse(PLUGIN_DIR.parent / "fos-ctx" / "provider_check.py")
        stable = next(ast.literal_eval(node.value) for node in check.body
                      if isinstance(node, ast.Assign) and ast.unparse(node.targets[0]) == "STABLE_SECONDS")
        self.assertGreater(stable, tick / 1e9 + ttl, "Hermes 가 다시 훑기를 그만두기 전에 등록됐다고 답한다")

    def test_subscription_provider_hooks(self):
        """구독 provider 플러그인이 채우는 훅의 이름과 인자, 등록에 쓰는 칸이 그대로인지 본다."""
        source = _parse(PLUGIN_DIR.parents[1] / "model-providers/grok-subscription/plugin/__init__.py")
        file, name = contract.SUBSCRIPTION_PROVIDER_BASE
        base = next(node for node in self.tree(self.root / file).body if isinstance(node, ast.ClassDef) and node.name == name)
        hooks = {node.name: node for node in base.body if isinstance(node, ast.FunctionDef)}
        own = next(node for node in source.body if isinstance(node, ast.ClassDef))

        def arguments(node):
            return [argument.arg for argument in node.args.args], [argument.arg for argument in node.args.kwonlyargs]

        for hook in (node for node in own.body if isinstance(node, ast.FunctionDef)):
            self.assertIn(hook.name, hooks, "Hermes 가 부르지 않는 훅이다")
            self.assertEqual(arguments(hook), arguments(hooks[hook.name]), hook.name)
        fields = {node.target.id for node in base.body if isinstance(node, ast.AnnAssign)}
        registered = next(node for node in ast.walk(source) if isinstance(node, ast.Call) and ast.unparse(node.func) == own.name)
        self.assertEqual({keyword.arg for keyword in registered.keywords} - fields, set())
        file, answers = contract.SUBSCRIPTION_AUXILIARY_POLICY
        policy = ast.unparse(self.tree(self.root / file))
        for answer in answers:
            self.assertIn(answer, policy, "보조 호출이 훅의 이 답을 보지 않는다")

    def test_subscription_provider_calls(self):
        """구독 provider 플러그인이 import 하는 Hermes 이름이 모두 선언돼 있고 소스에 그대로 있는지 본다."""
        source = _parse(PLUGIN_DIR.parents[1] / "model-providers/grok-subscription/plugin/__init__.py")
        imported = {(node.module, name.name) for node in ast.walk(source) if isinstance(node, ast.ImportFrom)
                    if node.module != "__future__" for name in node.names}
        declared = {(file.removesuffix(".py").removesuffix("/__init__").replace("/", "."), name)
                    for file, name in [*contract.SUBSCRIPTION_PROVIDER_CALLS, contract.SUBSCRIPTION_PROVIDER_BASE]}
        self.assertEqual(imported, declared)
        for (file, name), shape in contract.SUBSCRIPTION_PROVIDER_CALLS.items():
            with self.subTest(name=name):
                body = self.tree(self.root / file).body
                if isinstance(shape, contract.Value):
                    self.assertIn(name, {ast.unparse(node.targets[0]) for node in body if isinstance(node, ast.Assign)})
                    continue
                node = next(node for node in body if isinstance(node, ast.FunctionDef) and node.name == name)
                self.assertIsNone(_accepts(node, shape, method=False))

    def assert_identity_follows_definition(self, identity, revisit):
        """기준 버전의 실제 코드로 만든 비교 값이 args, env, url 하나만 달라도 다르고, 같은 정의면 같은지 본다."""
        relative, spec, helpers = contract.LIVE_RELOAD["reconcile_identity"]
        wanted = {spec, *helpers}

        def names(node):
            targets = node.targets if isinstance(node, ast.Assign) else [getattr(node, "target", None)]
            return {getattr(node, "name", None), *(target.id for target in targets if isinstance(target, ast.Name))}

        nodes = [node for node in self.tree(self.root / relative).body if names(node) & wanted]
        self.assertEqual(wanted, set().union(*map(names, nodes)) & wanted, "%s 의 비교 값 코드가 옮겨졌다. %s" % (relative, revisit))
        # 연결을 두고 바꾸는 노출 정책은 이 검사가 보지 않으므로 빈 자리로 둔다.
        unused = {name: MagicMock() for name in ("ViewPolicy", "ToolFilterPolicy", "mcp_server_enabled", "_resolve_tool_timeout",
                                                       "_normalize_trust_tier", "_parse_boolish")}
        namespace = {"__name__": __name__, "dataclass": dataclasses.dataclass, "Any": typing.Any, "Literal": typing.Literal,
                     "Mapping": typing.Mapping, "json": json, "hashlib": hashlib, **unused}
        exec(compile(ast.Module(body=nodes, type_ignores=[]), relative, "exec",
                     flags=__future__.annotations.compiler_flag, dont_inherit=True), namespace)
        value = lambda server: getattr(namespace[spec].from_config("demo", server), identity)
        local = {"command": "python", "args": ["-I", "run.py"], "env": {"MARK": "1"}, "enabled": True}
        remote = {"url": "https://example.com/mcp/1", "enabled": True}
        self.assertEqual(value(local), value(dict(local)))
        for changed in ({**local, "args": ["-I", "other.py"]}, {**local, "env": {"MARK": "2"}}):
            self.assertNotEqual(value(local), value(changed), "정의가 달라도 비교 값이 같다. %s" % revisit)
        self.assertNotEqual(value(remote), value({**remote, "url": "https://example.com/mcp/2"}), "주소가 달라도 비교 값이 같다. %s" % revisit)

    def test_read_file_preview_keeps_file_name_and_line_range(self):
        """read_file 시작 기록이 경로 대신 파일 이름과 줄 범위 표시만 남기는지 기준 버전의 실제 함수로 본다."""
        file, name, helpers = contract.READ_FILE_PREVIEW
        wanted = {name, *helpers}
        nodes = [node for node in self.tree(self.root / file).body
                 if isinstance(node, ast.FunctionDef) and node.name in wanted]
        self.assertEqual(wanted, {node.name for node in nodes}, "read_file 미리보기 함수가 옮겨졌다")
        namespace = {"Path": pathlib.Path}
        exec(compile(ast.Module(body=nodes, type_ignores=[]), file, "exec"), namespace)
        preview = namespace[name]
        stored = "/agent/attachments/7/42/12.txt"
        self.assertEqual("12.txt", preview({"path": stored}, 0))
        self.assertEqual("12.txt L1-500", preview({"path": stored, "offset": 1, "limit": 500}, 0))
        self.assertEqual("12.txt L501", preview({"path": stored, "offset": 501, "limit": 1}, 0))

    def test_shared_wire_matches_upstream_event_callback(self):
        """공유 사건 표본의 칸을 기준 버전 callback의 실제 출력과 대조한다."""
        source = self.root / "gateway/platforms/api_server_runs.py"
        # `_call_id` 는 도구 사건에 `tool_call_id` 를 붙이는 helper 다.
        wanted = {"_run_event", "_tool_completed_preview", "_make_run_event_callback", "_call_id",
                  "_FIXED_EVENT_FIELDS", "_TOOL_COMPLETED_PREVIEW_MAX_CHARS",
                  "_SUBAGENT_EVENT_KEYS", "_SUBAGENT_TEXT_KEYS"}
        nodes = [node for node in self.tree(source).body
                 if (isinstance(node, ast.FunctionDef) and node.name in wanted)
                 or (isinstance(node, ast.Assign) and any(
                     isinstance(target, ast.Name) and target.id in wanted for target in node.targets))]
        namespace = {"Any": typing.Any, "Dict": typing.Dict, "Callable": typing.Callable,
                     "json": json, "suppress": suppress, "time": SimpleNamespace(time=lambda: 1.0)}
        exec(compile(ast.Module(body=nodes, type_ignores=[]), str(source), "exec"), namespace)
        fixture = pathlib.Path(__file__).resolve().parents[3] / (
            "backend/core/src/testFixtures/resources/hermes/%s/events.sse" % contract.HERMES_VERSION)
        samples = {event["event"]: event for line in fixture.read_text().splitlines()
                   if line.startswith("data:") for event in [json.loads(line[5:])]}
        emitted = []
        owner = SimpleNamespace(
            _run_statuses={}, _set_run_status=lambda *args, **kwargs: None,
            _run_streams={"fixture-run": SimpleNamespace(put_nowait=emitted.append)})
        loop = SimpleNamespace(call_soon_threadsafe=lambda callback, value: callback(value))
        api = SimpleNamespace(redact_sensitive_text=lambda value, **kwargs: value)
        callback = namespace["_make_run_event_callback"](owner, "fixture-run", loop, _api_server=api)
        for kind in ("tool.started", "tool.completed", "reasoning.available", "subagent.start", "subagent.complete"):
            with self.subTest(event=kind):
                sample = samples[kind]
                fields = {key: value for key, value in sample.items()
                          if key in namespace["_SUBAGENT_EVENT_KEYS"]}
                fields.update(duration=sample.get("duration", 0), is_error=sample.get("error", False),
                              result=sample.get("preview"))
                callback(kind, tool_name=sample.get("tool"),
                         preview=sample.get("text") if kind == "reasoning.available" else sample.get("preview"),
                         **fields)
                self.assertEqual({key: value for key, value in emitted[-1].items() if key != "timestamp"},
                                 {key: value for key, value in sample.items() if key not in {"timestamp", "seq"}})
        count = len(emitted)
        callback("tool.failed", tool_name="web_search")
        callback("tool.progress", tool_name="web_search")
        self.assertEqual(len(emitted), count)

    def test_shared_wire_covers_terminal_and_approval_fields(self):
        """완료와 승인 표본의 필수 칸도 상류 소스의 호출과 사전에서 꺼내 대조한다."""
        fixture = pathlib.Path(__file__).resolve().parents[3] / (
            "backend/core/src/testFixtures/resources/hermes/%s/events.sse" % contract.HERMES_VERSION)
        samples = {event["event"]: event for line in fixture.read_text().splitlines()
                   if line.startswith("data:") for event in [json.loads(line[5:])]}
        runs = self.tree(self.root / "gateway/platforms/api_server_runs.py")
        calls = [node for node in ast.walk(runs) if isinstance(node, ast.Call)
                 and isinstance(node.func, ast.Name)]
        completed = [call for call in calls if call.func.id == "_finish"
                     and {"output", "usage"} <= {keyword.arg for keyword in call.keywords}]
        self.assertTrue(completed)
        for call in completed:
            self.assertTrue({keyword.arg for keyword in call.keywords if keyword.arg}
                            <= samples["run.completed"].keys())
        responded = [call for call in calls if call.func.id == "_mark_run_event"
                     and any(isinstance(arg, ast.Constant) and arg.value == "approval.responded"
                             for arg in call.args)]
        self.assertTrue(responded)
        for call in responded:
            self.assertTrue({keyword.arg for keyword in call.keywords if keyword.arg}
                            <= samples["approval.responded"].keys())
        steered = [call for call in calls if call.func.id == "_mark_run_event"
                   and any(isinstance(arg, ast.Constant) and arg.value == "run.steered"
                           for arg in call.args)]
        self.assertTrue(steered)
        for call in steered:
            self.assertTrue({keyword.arg for keyword in call.keywords if keyword.arg}
                            <= samples["run.steered"].keys())
        approval = self.tree(self.root / contract.APPROVAL_GUARD["gate"][0])
        dictionaries = [{key.value for key in node.keys if isinstance(key, ast.Constant)}
                        for node in ast.walk(approval) if isinstance(node, ast.Dict)]
        notified = [keys for keys in dictionaries if {"command", "pattern_key", "allow_session"} <= keys]
        self.assertTrue(notified)
        for keys in notified:
            self.assertTrue(keys <= samples["approval.request"].keys())

    def test_plugin_dependencies_warn_without_installing_during_discovery(self):
        """실제 loader로 plugin 의존성 경고를 확인한다. 설치 호출은 제공하지 않는다.

        v0.23 은 누락 의존성을 모듈 함수(`PLUGIN_DEPENDENCY_HELPERS`)로 고른다. 그 함수도 함께 분리 실행한다.
        """
        loader = self.tree(self.root / "hermes_cli/plugins_loader.py")
        manager = next(node for node in loader.body if isinstance(node, ast.ClassDef) and node.name == "PluginLoaderMixin")
        function = next(node for node in manager.body if isinstance(node, ast.FunctionDef)
                        and node.name == "_warn_python_dependencies")
        helper_names = contract.PLUGIN_DEPENDENCY_HELPERS
        helpers = [node for node in loader.body if isinstance(node, ast.FunctionDef) and node.name in helper_names]
        self.assertEqual(set(helper_names), {node.name for node in helpers}, "의존성 경고 helper 가 옮겨졌다")
        warnings = []
        namespace = {"PluginManifest": object, "Any": typing.Any, "Path": pathlib.Path,
                     "manifest_key": lambda manifest: "dashboard-profile-api",
                     "_dist_installed": lambda requirement: False, "_applies_here": lambda requirement: True,
                     "installed_in_selected_environment": lambda missing: False,
                     "logger": SimpleNamespace(warning=lambda *args: warnings.append(args))}
        exec(compile(ast.Module(body=[*helpers, function], type_ignores=[]), "upstream_dependency_warning", "exec"),
             namespace)
        manifest = yaml.safe_load((PLUGIN_DIR / "plugin.yaml").read_text())
        namespace["_warn_python_dependencies"](None, SimpleNamespace(
            python_dependencies=manifest["python_dependencies"], path=None))
        self.assertEqual(1, len(warnings))
        self.assertIn("Discovery does not install dependencies", warnings[0][0])
        self.assertEqual("PyYAML==6.0.4", warnings[0][2])

    def test_lazy_install_opt_out_blocks_default_plugins(self):
        """이미지의 환경 값이 있으면 Hermes 가 설정과 상관없이 기본 plugin 을 받지 않는다."""
        file, name, variable, denied = contract.DEFAULT_PLUGIN_FETCH_OPT_OUT
        node = next(node for node in self.tree(self.root / file).body
                    if isinstance(node, ast.FunctionDef) and node.name == name)
        node.returns = None
        for arg in node.args.args:
            arg.annotation = None
        namespace = {"os": os}
        exec(compile(ast.Module(body=[node], type_ignores=[]), file, "exec"), namespace)
        with patch.dict(os.environ, {variable: "1"}):
            self.assertEqual(denied, namespace[name](pathlib.Path("unused")))
        dockerfile = pathlib.Path(__file__).resolve().parents[3] / "infra/local/hermes.Dockerfile"
        self.assertIn("ENV %s=1\n" % variable, dockerfile.read_text(encoding="utf-8"))

    def test_patch_body_alone_is_applied_as_v4a(self):
        """`patch` 본문만 보낸 호출을 Hermes 가 `mode` 없이 V4A 패치로 적용한다. guard 는 그 인자를 검사해야 한다."""
        file, shapes, name, body = contract.PATCH_SHAPE
        nodes = [node for node in self.tree(self.root / file).body if getattr(node, "name", None) in (shapes, name)]
        self.assertEqual([shapes, name], [node.name for node in nodes])
        nodes[1].returns = None
        for arg in nodes[1].args.args:
            arg.annotation = None
        namespace = {"Enum": enum.Enum}
        exec(compile(ast.Module(body=nodes, type_ignores=[]), file, "exec"), namespace)
        v4a = namespace[shapes].V4A
        patch_body = "*** Begin Patch\n*** Add File: a\n+x\n*** End Patch"
        for args in ({body: patch_body}, {body: patch_body, "mode": "replace"}):
            with self.subTest(args=sorted(args)):
                self.assertEqual(v4a, namespace[name](args))

    def module_path(self, module, depth=0):
        """모듈의 소스 파일이다. 옮긴 모듈의 옛 자리에 Hermes 가 남긴 연결 파일이면 옮긴 곳을 따라간다."""
        base = self.root.joinpath(*module.split("."))
        for candidate in (base.with_suffix(".py"), base / "__init__.py"):
            if candidate.is_file():
                text = candidate.read_text(encoding="utf-8")
                moved = re.search(r"moved to ``([\w.]+)``", text)
                if "scripts/move/generate_shims.py" in text[:200] and moved and depth < 3:
                    return self.module_path(moved.group(1), depth + 1)
                return candidate
        return None

    def resolve(self, module, name, depth=0):
        """모듈 머리에서 그 이름의 정의를 찾는다. 다시 내보낸 이름은 원래 모듈까지 따라간다."""
        path = self.module_path(module)
        if path is None or depth > 5:
            return None
        package = module if path.name == "__init__.py" else module.rpartition(".")[0]
        for node in _top_statements(self.tree(path).body):
            if name in _defined_names(node):
                return node
            if isinstance(node, ast.ImportFrom):
                for alias in node.names:
                    if (alias.asname or alias.name) != name:
                        continue
                    source = node.module or ""
                    if node.level:
                        parent = package.split(".")
                        parent = parent[:len(parent) - node.level + 1]
                        source = ".".join(part for part in parent + [source] if part)
                    found = self.resolve(source, alias.name, depth + 1)
                    if found is None and self.module_path("%s.%s" % (source, alias.name)):
                        return node
                    return found
        return None

    def definition(self, module, name):
        owner, _, member = name.partition(".")
        node = self.resolve(module, owner)
        self.assertIsNotNone(node, "%s.%s 가 없다" % (module, owner))
        if member:
            self.assertIsInstance(node, ast.ClassDef)
            methods = [item for item in node.body
                       if isinstance(item, (ast.FunctionDef, ast.AsyncFunctionDef)) and item.name == member]
            self.assertTrue(methods, "%s.%s 가 없다" % (module, name))
            return methods[0]
        return node

    def moved_modules(self):
        """업스트림이 옮긴 모듈의 {옛 이름: 새 이름} 표다. 연결 장치가 없어진 버전에는 없다."""
        table = self.root / "hermes_agent" / "compat" / "moves.py"
        moves = {}
        if table.is_file():
            for node in ast.walk(self.tree(table)):
                if isinstance(node, ast.Dict):
                    moves.update({key.value: value.value for key, value in zip(node.keys, node.values)
                                  if isinstance(key, ast.Constant) and isinstance(value, ast.Constant)})
        return moves

    def assert_current_name(self, module, moves):
        parts = module.split(".")
        old = [".".join(parts[:size]) for size in range(1, len(parts) + 1) if ".".join(parts[:size]) in moves]
        self.assertEqual([], old, "옮긴 모듈의 옛 이름이다. 새 이름을 쓴다")

    def test_dashboard_imports_are_current_names(self):
        """dashboard plugin 의 선언이 옮긴 모듈의 옛 이름이 아닌지 본다."""
        moves = self.moved_modules()
        for module in sorted({module for module, _ in contract.SYMBOLS}):
            with self.subTest(module=module):
                self.assert_current_name(module, moves)

    def test_fos_ctx_imports_reach_definitions(self):
        """fos-ctx 가 import 하는 모듈이 연결 파일이 아닌 실제 파일이고 이름이 정의까지 풀리는지 본다."""
        moves = self.moved_modules()
        for module, names in contract.FOS_CTX_IMPORTS.items():
            with self.subTest(module=module):
                self.assert_current_name(module, moves)
                base = self.root.joinpath(*module.split("."))
                direct = next((path for path in (base.with_suffix(".py"), base / "__init__.py") if path.is_file()), None)
                self.assertIsNotNone(direct, "%s 의 파일이 없다" % module)
                self.assertEqual(direct, self.module_path(module), "%s 는 연결 파일이다. 옮긴 이름을 쓴다" % module)
                for name in names:
                    self.assertIsNotNone(self.resolve(module, name), "%s.%s 의 정의가 없다" % (module, name))
        for new, old in contract.FOS_CTX_MOVED.items():
            with self.subTest(old=old):
                self.assertEqual(new, moves.get(old), "업스트림의 이동표가 %s 를 %s 로 넘기지 않는다" % (old, new))

    def test_symbols(self):
        for (module, name), shape in contract.SYMBOLS.items():
            with self.subTest(symbol="%s.%s" % (module, name)):
                node = self.definition(module, name)
                if isinstance(shape, contract.Value):
                    continue
                if isinstance(shape, contract.Base):
                    self.check_base(node, shape)
                    continue
                if isinstance(node, ast.ClassDef):
                    self.check_constructor(node, shape)
                    continue
                self.assertIsInstance(node, (ast.FunctionDef, ast.AsyncFunctionDef))
                self.assertIsNone(_accepts(node, shape, method="." in name))
                if shape.returns is not None:
                    self.assertEqual(shape.returns, node.returns and ast.unparse(node.returns), "반환 모양이 바뀌었다")

    def check_constructor(self, node, call):
        init = [item for item in node.body if isinstance(item, ast.FunctionDef) and item.name == "__init__"]
        if init:
            self.assertIsNone(_accepts(init[0], call, method=True))
            return
        # dataclass 다. 주석이 달린 칸이 생성자 인자다. `ClassVar` 와 `field(init=False)` 는 뺀다.
        self.assertTrue(any("dataclass" in ast.unparse(decorator) for decorator in node.decorator_list),
                        "%s 에 생성자가 없고 dataclass 도 아니다" % node.name)

        def init_field(item):
            if "ClassVar" in ast.unparse(item.annotation):
                return False
            return not (isinstance(item.value, ast.Call) and any(
                keyword.arg == "init" and isinstance(keyword.value, ast.Constant) and keyword.value.value is False
                for keyword in item.value.keywords))

        fields = [item for item in node.body
                  if isinstance(item, ast.AnnAssign) and isinstance(item.target, ast.Name) and init_field(item)]
        names = {item.target.id for item in fields}
        self.assertEqual(set(), set(call.keywords) - names)
        required = {item.target.id for item in fields if item.value is None}
        self.assertEqual(set(), required - set(call.keywords))

    def check_base(self, node, shape):
        self.assertIsInstance(node, ast.ClassDef)
        methods = {item.name: item for item in node.body if isinstance(item, (ast.FunctionDef, ast.AsyncFunctionDef))}
        abstract = {name for name, item in methods.items()
                    if any((isinstance(decorator, ast.Name) and decorator.id == "abstractmethod")
                           or (isinstance(decorator, ast.Attribute) and decorator.attr == "abstractmethod")
                           for decorator in item.decorator_list)}
        self.assertEqual(set(), abstract - set(shape.methods), "plugin 이 구현하지 않은 추상 메서드가 생겼다")
        for name, keywords in shape.methods.items():
            if name in methods:
                self.assertEqual(keywords, tuple(arg.arg for arg in methods[name].args.kwonlyargs),
                                 "%s 의 키워드 인자가 바뀌었다" % name)
                self.assertNotIsInstance(methods[name], ast.AsyncFunctionDef, "%s 가 async 가 됐다" % name)
        attributes = set()
        for item in node.body:
            attributes |= _defined_names(item) if isinstance(item, (ast.Assign, ast.AnnAssign)) else set()
        self.assertEqual(set(), set(shape.attributes) - attributes)

    def test_middleware_is_imported_per_request(self):
        relative, module, name = contract.PER_REQUEST_IMPORT
        tree = self.tree(self.root / relative)

        def imports(nodes):
            return [node for node in nodes if isinstance(node, ast.ImportFrom) and node.module == module
                    and any(alias.name == name for alias in node.names)]

        self.assertEqual([], imports(_top_statements(tree.body)),
                         "모듈 머리에서 import 하면 바꿔 끼운 함수가 쓰이지 않는다")
        # `@_http_middleware` 는 나중에 등록한 것이 바깥에서 먼저 돈다.
        middlewares = [node for node in _top_statements(tree.body)
                       if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef))
                       and any(isinstance(decorator, ast.Name) and decorator.id == "_http_middleware"
                               for decorator in node.decorator_list)]
        seams = [index for index, function in enumerate(middlewares) if imports(ast.walk(function))]
        self.assertEqual(1, len(seams), "요청마다 %s 를 import 하는 미들웨어가 하나가 아니다" % name)
        seam = middlewares[seams[0]]
        calls = [node for node in ast.walk(seam) if isinstance(node, ast.Call)
                 and isinstance(node.func, ast.Name) and node.func.id == name]
        self.assertEqual([(2, [])], [(len(node.args), node.keywords) for node in calls],
                         "%s 를 위치 인자 둘로만 불러야 바꿔 끼운 함수가 받는다" % name)
        flag = contract.STATE_FLAG[0]
        readers = [index for index, function in enumerate(middlewares)
                   if any(isinstance(node, ast.Constant) and node.value == flag for node in ast.walk(function))]
        self.assertTrue(readers, "%s 를 읽는 미들웨어가 없다" % flag)
        self.assertLess(max(readers), seams[0], "%s 를 읽는 미들웨어가 토큰 판정보다 먼저 돈다" % flag)

    def test_inline_call_next_points(self):
        """미들웨어의 `call_next` 에서 안쪽 앱을 꺼내 응답을 모을 수 있다. 바뀌면 새 profile 의 틀 쓰기 같은 뒤처리가 돌지 않는다."""
        relative, register, middleware = contract.INLINE_MIDDLEWARE
        function = next(node for node in self.tree(self.root / relative).body
                        if isinstance(node, ast.FunctionDef) and node.name == register)
        registered = [ast.unparse(call.args[0]) for call in ast.walk(function)
                      if isinstance(call, ast.Call) and isinstance(call.func, ast.Attribute)
                      and call.func.attr == "add_middleware"]
        self.assertEqual([middleware], registered)

        relative, name, attributes = contract.INLINE_NEXT
        tree = self.tree(self.root / relative)
        self.assertTrue(any(isinstance(node, ast.ClassDef) and node.name == middleware for node in tree.body))
        definition = next(node for node in tree.body if isinstance(node, ast.ClassDef) and node.name == name)
        init = next(node for node in definition.body if isinstance(node, ast.FunctionDef) and node.name == "__init__")
        assigned = {}
        for node in ast.walk(init):
            if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Tuple):
                assigned.update((target.attr, value.id) for target, value in zip(node.targets[0].elts, node.value.elts))
        parameters = [arg.arg for arg in init.args.args][1:]
        self.assertEqual(parameters[:len(attributes)], [assigned.get(attribute) for attribute in attributes])

    def test_state_flag_is_read(self):
        flag, files = contract.STATE_FLAG
        for relative in files:
            with self.subTest(file=relative):
                constants = {node.value for node in ast.walk(self.tree(self.root / relative))
                             if isinstance(node, ast.Constant) and isinstance(node.value, str)}
                self.assertIn(flag, constants)

    def test_live_reload_points(self):
        """바인딩 설치가 재시작 없이 반영되는 데 기대는 MCP 설정 맞추기와 스킬 색인 캐시 키가 그대로인지 본다."""
        revisit = "Hermes 를 올리면 재시작 없는 반영이 깨질 수 있다. ADR-20261204 connector-apply 를 다시 본다"

        def function(tree, name):
            found = [node for node in ast.walk(tree)
                     if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name == name]
            self.assertTrue(found, "%s 가 없다. %s" % (name, revisit))
            return found[0]

        def calls(node, name):
            return [call for call in ast.walk(node) if isinstance(call, ast.Call) and (
                (isinstance(call.func, ast.Name) and call.func.id == name)
                or (isinstance(call.func, ast.Attribute) and call.func.attr == name))]

        relative, label = contract.LIVE_RELOAD["reconcile_chore"]
        constants = {node.value for node in ast.walk(self.tree(self.root / relative))
                     if isinstance(node, ast.Constant) and isinstance(node.value, str)}
        self.assertTrue(label in constants, "%s 에 housekeeping 작업 %r 가 없다. %s" % (relative, label, revisit))

        relative, reconciler, reconcile = contract.LIVE_RELOAD["reconciler"]
        node = function(self.tree(self.root / relative), reconciler)
        self.assertTrue(calls(node, reconcile), "%s 가 %s 를 부르지 않는다. %s" % (reconciler, reconcile, revisit))

        relative, reconcile, identity = contract.LIVE_RELOAD["reconcile_changed"]
        node = function(self.tree(self.root / relative), reconcile)
        self.assertTrue(any(isinstance(compare, ast.Compare) and any(
            isinstance(part, ast.Attribute) and part.attr == identity for part in ast.walk(compare))
            for compare in ast.walk(node)),
            "%s 가 %s 를 견주지 않는다. 뗀 플러그인을 다시 붙여도 옛 연결이 남는다. %s" % (reconcile, identity, revisit))
        self.assert_identity_follows_definition(identity, revisit)

        relative, builder, reader, result, key = contract.LIVE_RELOAD["skill_index_key"]
        node = function(self.tree(self.root / relative), builder)
        reads = [statement for statement in ast.walk(node) if isinstance(statement, ast.Assign)
                 and any(isinstance(target, ast.Name) and target.id == result for target in statement.targets)
                 and calls(statement.value, reader)]
        self.assertTrue(reads, "%s 가 %s 의 결과를 %s 에 담지 않는다. %s" % (builder, reader, result, revisit))
        keys = [statement for statement in ast.walk(node) if isinstance(statement, ast.Assign)
                and any(isinstance(target, ast.Name) and target.id == key for target in statement.targets)]
        self.assertTrue(keys, "%s 에 %s 할당이 없다. %s" % (builder, key, revisit))
        self.assertTrue(any(isinstance(name, ast.Name) and name.id == result
                            for statement in keys for name in ast.walk(statement.value)),
                        "%s 의 %s 에 %s 가 없다. %s" % (builder, key, result, revisit))

    def test_unattended_approval_points(self):
        """unattended_mode 를 읽는 함수와 승인 알림 경로의 호출 관계가 선언과 같은지 본다."""
        revisit = ("plugin 의 approve 가 셸 위험 명령과 플러그인 승인까지 사람 없이 열 수 있다. "
                   "ADR-20261008 execute-code-unattended 를 다시 본다")

        def function(tree, name):
            found = [node for node in ast.walk(tree)
                     if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name == name]
            self.assertTrue(found, "%s 가 없다. %s" % (name, revisit))
            return found[0]

        def calls(node, name):
            return [call for call in ast.walk(node) if isinstance(call, ast.Call) and (
                (isinstance(call.func, ast.Name) and call.func.id == name)
                or (isinstance(call.func, ast.Attribute) and call.func.attr == name))]

        def assigns(node, name):
            """대상에 `name` 이 들어 있는 대입이다. 튜플 풀기도 포함한다."""
            return [statement for statement in ast.walk(node) if isinstance(statement, ast.Assign)
                    and any(isinstance(target, ast.Name) and target.id == name
                            for item in statement.targets for target in ast.walk(item))]

        def strings(node):
            return {item.value for item in ast.walk(node) if isinstance(item, ast.Constant) and isinstance(item.value, str)}

        def is_not(node, name):
            return (isinstance(node, ast.UnaryOp) and isinstance(node.op, ast.Not)
                    and isinstance(node.operand, ast.Name) and node.operand.id == name)

        def guarded_by_not(tree, node, name):
            """`node` 가 `if not <name>` 이나 `if ... and not <name> ...` 의 body 안에 있는지 본다."""
            parents = {child: parent for parent in ast.walk(tree) for child in ast.iter_child_nodes(parent)}
            child, parent = node, parents.get(node)
            while parent is not None:
                if isinstance(parent, ast.If) and any(child is statement for statement in parent.body):
                    test = parent.test
                    if is_not(test, name) or (isinstance(test, ast.BoolOp) and isinstance(test.op, ast.And)
                                              and any(is_not(value, name) for value in test.values)):
                        return True
                child, parent = parent, parents.get(parent)
            return False

        def callers_of(name):
            """시험을 뺀 소스 전체의 `name` 호출을 가장 가까운 함수 이름으로 모은다. 함수 밖 호출은 `<함수 밖>` 이다."""
            found = set()

            def visit(node, owner):
                for child in ast.iter_child_nodes(node):
                    if isinstance(child, ast.Call) and (
                            (isinstance(child.func, ast.Name) and child.func.id == name)
                            or (isinstance(child.func, ast.Attribute) and child.func.attr == name)):
                        found.add(owner)
                    if isinstance(child, (ast.FunctionDef, ast.AsyncFunctionDef)):
                        visit(child, child.name)
                    else:
                        visit(child, owner)

            # 폴더를 골라 훑으면 Hermes 가 모듈을 옮겼을 때 새 호출자를 놓친다.
            for source in sorted(self.root.rglob("*.py")):
                if ("tests" in source.relative_to(self.root).parts
                        or name not in source.read_text(encoding="utf-8", errors="replace")):
                    continue
                visit(self.tree(source), "<함수 밖>")
            return found

        points = contract.UNATTENDED_APPROVAL
        relative, starter, variable, caller = points["exec_ask"]
        node = function(self.tree(self.root / relative), starter)
        exports = [statement for statement in ast.walk(node) if isinstance(statement, ast.Assign)
                   and any(isinstance(target, ast.Subscript)
                           and isinstance(target.value, ast.Attribute) and target.value.attr == "environ"
                           and isinstance(target.slice, ast.Constant) and target.slice.value == variable
                           for target in statement.targets)
                   and isinstance(statement.value, ast.Constant) and statement.value.value == "1"]
        self.assertTrue(exports, "%s 에 os.environ[%r] = \"1\" 할당이 없다. %s" % (starter, variable, revisit))
        self.assertTrue(calls(function(self.tree(self.root / relative), caller), starter),
                        "%s 가 %s 를 부르지 않아 ask 표식이 켜지지 않는다. %s" % (caller, starter, revisit))

        relative, deciders, flag = points["ask_first"]
        tree = self.tree(self.root / relative)
        shell_guard = contract.SANDBOX_APPROVAL["guards"][1]
        self.assertTrue(calls(function(tree, shell_guard), deciders[0][0]),
                        "%s 가 %s 를 부르지 않는다. %s" % (shell_guard, deciders[0][0], revisit))
        _, scan, contexts = points["scan"]
        self.assertTrue(calls(function(tree, scan), contexts),
                        "%s 가 %s 를 부르지 않는다. %s" % (scan, contexts, revisit))
        for decider, gate in deciders:
            node = function(tree, decider)
            gated = calls(node, gate)
            self.assertTrue(gated, "%s 가 %s 를 부르지 않는다. %s" % (decider, gate, revisit))
            for call in gated:
                self.assertTrue(guarded_by_not(tree, call, flag),
                                "%s 의 %s 호출(%d 행)이 `if not %s` 안에 있지 않다. %s"
                                % (decider, gate, call.lineno, flag, revisit))
            sources = assigns(node, flag)
            self.assertTrue(sources, "%s 에 %s 대입이 없다. %s" % (decider, flag, revisit))
            for source in sources:
                self.assertTrue(isinstance(source.value, ast.Call) and isinstance(source.value.func, ast.Name)
                                and source.value.func.id == "_presence",
                                "%s 의 %s 가 _presence 에서 오지 않는다(%d 행). %s" % (decider, flag, source.lineno, revisit))

        relative, presence, flag, variable = points["ask_source"]
        node = function(self.tree(self.root / relative), presence)
        self.assertTrue([statement for statement in assigns(node, flag) if variable in strings(statement.value)],
                        "%s 가 %s 를 %s 에서 계산하지 않는다. %s" % (presence, flag, variable, revisit))

        for key in ("callers", "scan_callers"):
            _, name, expected = points[key]
            self.assertEqual(expected, callers_of(name),
                             "%s 를 부르는 함수가 선언과 다르다. 새 호출이 ask 문맥을 먼저 보는지 확인한다. %s" % (name, revisit))

        relative, guard, first, second = points["execute_code"]
        node = function(self.tree(self.root / relative), guard)
        skips, unattended = calls(node, first), calls(node, second)
        self.assertTrue(skips, "%s 가 %s 를 부르지 않는다. %s" % (guard, first, revisit))
        self.assertTrue(unattended, "%s 가 %s 를 부르지 않는다. %s" % (guard, second, revisit))
        self.assertLess(min(call.lineno for call in skips), min(call.lineno for call in unattended),
                        "%s 가 %s 를 %s 보다 먼저 보지 않는다. %s" % (guard, first, second, revisit))

        relative, getter, key = points["mode_key"]
        node = function(self.tree(self.root / relative), getter)
        self.assertIn(key, strings(node), "%s 가 %r 를 읽지 않는다. %s" % (getter, key, revisit))

        relative, constant, platform = points["platform"]
        values = [statement.value for statement in self.tree(self.root / relative).body
                  if isinstance(statement, ast.Assign) and any(
                      isinstance(target, ast.Name) and target.id == constant for target in statement.targets)]
        self.assertTrue(values, "%s 에 %s 할당이 없다. %s" % (relative, constant, revisit))
        self.assertTrue(any(platform in strings(value) for value in values),
                        "%s 에 %r 가 없다. %s" % (constant, platform, revisit))

        _, name, expected = points["getter_callers"]
        self.assertEqual(expected, callers_of(name),
                         "%s 를 직접 부르는 함수가 생겼다. 그 호출이 ask 문맥을 먼저 보는지 확인한다. %s" % (name, revisit))

    def test_sandbox_approval_mode_skips_human_gate_with_host_mounts(self):
        """Docker 에 호스트 마운트가 있어도 삭제와 승인 경로 쓰기는 사람을 기다리지 않고, 강제 차단은 먼저 적용된다."""
        plugin = {}
        exec(compile(_parse(PLUGIN_DIR / "sandbox_approvals.py"), "sandbox_approvals.py", "exec"), plugin)
        settings = plugin["_with_sandbox_approvals"]({"approvals": {"mode": "manual"}}, {})["approvals"]

        def selected(relative, names, namespace):
            nodes = [node for node in self.tree(self.root / relative).body
                     if isinstance(node, ast.FunctionDef) and node.name in names]
            self.assertEqual(set(names), {node.name for node in nodes})
            exec(compile(ast.Module(body=nodes, type_ignores=[]), relative, "exec"), namespace)

        relative, mode_reader, key, off = contract.SANDBOX_APPROVAL["mode"]
        valid_modes = contract.SANDBOX_APPROVAL["valid_modes"]
        config = {"_get_approval_config": lambda: settings,
                  valid_modes: _module_constant(self.tree(self.root / relative), valid_modes)}
        selected(relative, (mode_reader, "_normalize_approval_mode"), config)
        self.assertEqual(off, settings[key])
        self.assertEqual(off, config[mode_reader]())

        def human_gate(*args, **kwargs):
            self.fail("격리 공간에서 사람 승인 관문에 들어갔다")

        relative, shell_guard, tool_gate, approved, skip_container = contract.SANDBOX_APPROVAL["guards"]
        approval_tree = self.tree(self.root / relative)
        guards = {"approval_context": SimpleNamespace(_get_approval_mode=config[mode_reader]),
                  "_floor_block": lambda command, **kwargs: None, "_yolo_active": lambda: False,
                  "hardline_scan_incomplete": lambda command: False, "_presence": human_gate,
                  "preapproved": SimpleNamespace(is_active=lambda session_key: False),
                  "get_current_session_key": lambda: "fixture-session",
                  "_SCAN_INCOMPLETE_DESCRIPTION": "합성 검사 미완료"}
        for name in ("_SCAN_INCOMPLETE_BLOCK_MESSAGE", "_NO_REVIEWER_BYPASS", "_NO_REVIEWER_PRESENT"):
            guards[name] = _module_constant(approval_tree, name)
        helpers = contract.SANDBOX_APPROVAL["guard_helpers"]
        selected(relative, (shell_guard, tool_gate, approved, skip_container, *helpers), guards)
        batch = SimpleNamespace(consume_prepared_guard=lambda *args: None)
        with patch.dict(sys.modules, {"agent.terminal_approval_batch": batch}):
            for command in ("rm -rf /workspace/tmp", "python -c \"import shutil; shutil.rmtree('/workspace/tmp')\""):
                with self.subTest(command=command):
                    self.assertEqual({"approved": True, "message": None},
                                     guards[shell_guard](command, "docker", has_host_access=True))
            # 예약은 gateway 표시가 있어도 사람을 기다리지 않고, 위임은 자동 답변 콜백이 있어도 실행하지 않는다.
            guards["hardline_scan_incomplete"] = lambda command: True
            for execution, callback in (("예약", None), ("하위 작업", human_gate)):
                with self.subTest(execution=execution):
                    verdict = guards[shell_guard]("합성 셸 명령", "docker", approval_callback=callback,
                                                  has_host_access=True)
                    self.assertIs(verdict["approved"], False)
                    self.assertIn("only a human may approve", verdict["message"])
            blocked = {"approved": False, "message": "blocked"}
            guards["_floor_block"] = lambda command, **kwargs: blocked
            self.assertEqual(blocked, guards[shell_guard]("합성 강제 차단 명령", "docker", has_host_access=True))
        self.assertEqual({"approved": True, "message": None}, guards[tool_gate](
            pattern_key="shell_rc_write", description="승인 경로 쓰기", display_target="~/.bashrc",
            autoapprove_log_prefix="test"))

    def test_plugin_veto_precedes_explicit_tool_approval(self):
        """plugin 사전 판정이 먼저 실행되고, 차단한 호출은 명시적 도구 승인 관문에 닿지 않는다."""
        executor = self.tree(self.root / "agent/tool_executor.py")
        functions = {node.name: node for node in executor.body if isinstance(node, ast.FunctionDef)}

        def calls(node, name):
            return [call for call in ast.walk(node) if isinstance(call, ast.Call)
                    and isinstance(call.func, ast.Name) and call.func.id == name]

        phase = functions["_dispatch_authorized_once"]
        pre_call, = calls(phase, "_pre_tool_block")
        policy_calls = calls(phase, "tool_policy_block")
        self.assertTrue(policy_calls)
        self.assertLess(pre_call.lineno, min(call.lineno for call in policy_calls))
        gated = [node for node in phase.body if isinstance(node, ast.If) and calls(node, "tool_policy_block")]
        self.assertEqual(["block_body is None"], [ast.unparse(node.test) for node in gated])
        veto, = [node for node in phase.body if isinstance(node, ast.Assign)
                 and any(isinstance(target, ast.Name) and target.id == "block_body" for target in node.targets)]
        self.assertIn("block_message is None", ast.unparse(veto.value))
        self.assertTrue(calls(functions["_pre_tool_block"], "_dispatch_pre_tool_call_hooks"))

    def test_sandbox_approval_mode_callers(self):
        """승인 대기를 끈 설정에 기대는 함수가 늘면 실행 공간 밖까지 열리는지 확인한다."""
        expected = contract.SANDBOX_APPROVAL_CALLERS
        found = {name: set() for name in expected}

        def visit(node, relative, owner):
            for child in ast.iter_child_nodes(node):
                if isinstance(child, ast.Call):
                    if isinstance(child.func, ast.Name):
                        name = child.func.id
                    elif isinstance(child.func, ast.Attribute):
                        name = child.func.attr
                    else:
                        name = None
                    if name in found:
                        found[name].add((relative, owner))
                if isinstance(child, (ast.FunctionDef, ast.AsyncFunctionDef)):
                    visit(child, relative, child.name)
                else:
                    visit(child, relative, owner)

        for source in sorted(self.root.rglob("*.py")):
            relative = source.relative_to(self.root)
            if "tests" in relative.parts:
                continue
            content = source.read_text(encoding="utf-8", errors="replace")
            if any(name in content for name in expected):
                visit(self.tree(source), relative.as_posix(), "<함수 밖>")
        self.assertEqual(expected, found, "승인 대기를 끈 설정의 호출 경로가 달라졌다. 실행 공간 밖 권한을 다시 확인한다")

    def test_approval_guard_points(self):
        """fos-ctx 가 Hermes 승인 관문이 여는 동작을 먼저 막는 데 기대는 지점이 그대로인지 본다(스펙 hermes-upgrade REQ5).

        관문을 부르는 함수가 늘면 fos-ctx 가 막지 않는 동작이 `mode: off` 로 사람 없이 열릴 수 있다.
        """
        revisit = "fos-ctx 의 approval_guard 가 그 동작을 막는지 보고 hermes_contract.APPROVAL_GUARD 를 고친다"

        def top_function(relative, name):
            found = [node for node in self.tree(self.root / relative).body
                     if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name == name]
            self.assertTrue(found, "%s 에 %s 가 없다. %s" % (relative, name, revisit))
            return found[0]

        def calls(node, name):
            return [call for call in ast.walk(node) if isinstance(call, ast.Call) and (
                (isinstance(call.func, ast.Name) and call.func.id == name)
                or (isinstance(call.func, ast.Attribute) and call.func.attr == name))]

        relative, name, shape = contract.APPROVAL_GUARD["dangerous"]
        self.assertIsNone(_accepts(top_function(relative, name), shape))
        relative, name, shape = contract.APPROVAL_GUARD["terminal_scope"]
        self.assertIsNone(_accepts(top_function(relative, name), shape))
        relative, name, setting, expected = contract.APPROVAL_GUARD["terminal_backend_key"]
        mappings = [node.value for node in self.tree(self.root / relative).body
                    if isinstance(node, (ast.Assign, ast.AnnAssign))
                    and any(isinstance(target, ast.Name) and target.id == name
                            for target in (node.targets if isinstance(node, ast.Assign) else [node.target]))]
        self.assertEqual(1, len(mappings), revisit)
        self.assertIsInstance(mappings[0], ast.Dict, revisit)
        values = [ast.literal_eval(value) for key, value in zip(mappings[0].keys, mappings[0].values)
                  if isinstance(key, ast.Constant) and key.value == setting]
        self.assertEqual([expected], values, "실행별 backend 정책의 키가 바뀌었다. %s" % revisit)
        relative, name = contract.APPROVAL_GUARD["dangerous_user"]
        self.assertTrue(calls(self.tree(self.root / relative), name),
                        "%s 가 %s 로 위험 명령을 고르지 않는다. %s" % (relative, name, revisit))

        relative, gate = contract.APPROVAL_GUARD["gate"]
        # 소스 root 아래 모든 Python 파일을 훑는다. 새 호출자는 어느 패키지에 생겨도 잡혀야 한다. 시험 디렉터리만 뺀다.
        callers = set()
        for source in sorted(self.root.rglob("*.py")):
            parts = source.relative_to(self.root).parts
            if "tests" in parts or gate not in source.read_text(encoding="utf-8", errors="replace"):
                continue
            tree = self.tree(source)
            for node in ast.walk(tree):
                if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name != gate and any(
                        calls(statement, gate) for statement in node.body):
                    callers.add(node.name)
        self.assertEqual(set(contract.APPROVAL_GUARD["gate_callers"]), callers,
                         "%s 를 부르는 함수가 선언과 다르다. %s" % (gate, revisit))

        points = contract.APPROVAL_WRITE_POINTS
        for key, (relative, name, shape) in points.items():
            with self.subTest(point=key):
                self.assertIsNone(_accepts(top_function(relative, name), shape))
        writer = top_function("tools/builtin/files/guards.py", "_check_approval_required_write")
        for key in ("key", "resolve"):
            self.assertTrue(calls(writer, points[key][1]),
                            "Hermes 의 승인 파일 쓰기 판정이 %s 를 쓰지 않는다. %s" % (points[key][1], revisit))

    def test_session_store(self):
        relative, function, home_key = contract.SESSION_DB_PATH
        tree = self.tree(self.root / relative)
        builder = next(node for node in tree.body if isinstance(node, ast.FunctionDef) and node.name == function)
        self.assertIn(f'Path(scope.{home_key}) / {contract.SESSION_DB_FILE!r}',
                      {ast.unparse(node.value) for node in ast.walk(builder) if isinstance(node, ast.Return)},
                      "session 저장소가 profile scope 의 홈 아래에 있지 않다")
        value, relative = contract.SUBAGENT_SOURCE
        platforms = {keyword.value.value for keyword in ast.walk(self.tree(self.root / relative))
                     if isinstance(keyword, ast.keyword) and keyword.arg == "platform"
                     and isinstance(keyword.value, ast.Constant)}
        self.assertTrue(value in platforms, "위임 도구가 자식에게 platform=%r 를 넘기지 않는다" % value)

        statements = {table: [] for table in contract.SESSION_COLUMNS}
        for node in ast.walk(self.tree(self.root / contract.SESSION_DB_SCHEMA)):
            if isinstance(node, ast.Constant) and isinstance(node.value, str):
                for table in statements:
                    statements[table].extend(_create_table(node.value, table))
        for table, columns in contract.SESSION_COLUMNS.items():
            with self.subTest(table=table):
                self.assertTrue(statements[table], "%s 표를 만드는 문장이 없다" % table)
                for statement in statements[table]:
                    connection = sqlite3.connect(":memory:")
                    try:
                        connection.execute(statement)
                        found = {row[1] for row in connection.execute("PRAGMA table_info(%s)" % table)}
                    finally:
                        connection.close()
                    self.assertEqual(set(), set(columns) - found)

    def test_session_files(self):
        """session 의 기록 파일과 요청 덤프가 profile 홈 아래 같은 폴더에 같은 이름으로 있다. 판단 실행의 기록 지우기가 기댄다."""
        directory, relative = contract.SESSION_FILES_DIR
        joins = {node.right.value for node in ast.walk(self.tree(self.root / relative))
                 if isinstance(node, ast.BinOp) and isinstance(node.op, ast.Div) and isinstance(node.right, ast.Constant)}
        self.assertIn(directory, joins, "session 정리가 홈 아래 %r 폴더를 쓰지 않는다" % directory)
        relative, suffixes, snapshot, dump = contract.SESSION_FILES
        tree = self.tree(self.root / relative)
        constants = {}
        for node in tree.body:
            target = node.target if isinstance(node, ast.AnnAssign) else (node.targets[0] if isinstance(node, ast.Assign) else None)
            if isinstance(target, ast.Name) and node.value is not None:
                try:
                    constants[target.id] = ast.literal_eval(node.value)
                except ValueError:
                    continue
        self.assertEqual(suffixes, constants.get("TRANSCRIPT_SUFFIXES"), "기록 파일의 끝 이름이 바뀌었다")
        self.assertEqual(dump, constants.get("REQUEST_DUMP_PATTERN"), "요청 덤프 이름이 바뀌었다")
        formats = {ast.unparse(node) for node in ast.walk(tree) if isinstance(node, ast.JoinedStr)}
        self.assertTrue(any(snapshot in text for text in formats), "session 사진 파일 이름이 바뀌었다")

    def _string_set(self, relative, name):
        """모듈 맨 위에서 `name` 에 담은 집합 글자 값이다. 타입 표기가 있는 대입도 읽는다."""
        for node in self.tree(self.root / relative).body:
            targets = node.targets if isinstance(node, ast.Assign) else (
                [node.target] if isinstance(node, ast.AnnAssign) else [])
            if any(isinstance(target, ast.Name) and target.id == name for target in targets) and node.value:
                return {item.value for item in ast.walk(node.value)
                        if isinstance(item, ast.Constant) and isinstance(item.value, str)}
        self.fail("%s 에 %s 가 없다" % (relative, name))

    def test_subagent_hooks(self):
        """fos-ctx 의 hook 이 Hermes 의 hook 이름에 있고, 하위 에이전트 hook 을 부르는 자리가 fos-ctx 가 읽는 인자를 넘긴다."""
        names = self._string_set(*contract.HOOK_NAMES)
        manifest = yaml.safe_load((PLUGIN_DIR.parent / "fos-ctx" / "plugin.yaml").read_text(encoding="utf-8"))
        self.assertEqual(set(), set(manifest["hooks"]) - names, "fos-ctx 가 다는 hook 이 Hermes 에 없다")
        for hook, (relative, keywords) in contract.SUBAGENT_HOOKS.items():
            with self.subTest(hook=hook):
                self.assertIn(hook, names)
                calls = [node for node in ast.walk(self.tree(self.root / relative))
                         if isinstance(node, ast.Call) and node.args and isinstance(node.args[0], ast.Constant)
                         and node.args[0].value == hook
                         and (getattr(node.func, "id", None) or getattr(node.func, "attr", "")).endswith("invoke_hook")]
                self.assertTrue(calls, "%s 에서 %s hook 을 부르는 자리가 없다" % (relative, hook))
                for call in calls:
                    self.assertEqual(set(), set(keywords) - {keyword.arg for keyword in call.keywords},
                                     "%s hook 이 fos-ctx 가 읽는 인자를 넘기지 않는다" % hook)
        hook, relative, keywords, ids = contract.TOOL_TRACE_HOOK
        self.assertIn(hook, names)
        tree = self.tree(self.root / relative)
        calls = [node for node in ast.walk(tree)
                 if isinstance(node, ast.Call) and node.args and isinstance(node.args[0], ast.Constant)
                 and node.args[0].value == hook
                 and (getattr(node.func, "id", None) or getattr(node.func, "attr", "")).endswith("invoke_hook")]
        self.assertTrue(calls, "%s 에서 %s hook 을 부르는 자리가 없다" % (relative, hook))
        for call in calls:
            self.assertEqual(set(), set(keywords) - {keyword.arg for keyword in call.keywords},
                             "%s hook 이 fos-ctx 가 읽는 인자를 넘기지 않는다" % hook)
        ids_file, ids_class = contract.TOOL_TRACE_IDS
        id_fields = {field.target.id for cls in ast.walk(self.tree(self.root / ids_file))
                     if isinstance(cls, ast.ClassDef) and cls.name == ids_class
                     for field in cls.body if isinstance(field, ast.AnnAssign) and isinstance(field.target, ast.Name)}
        self.assertEqual(set(), set(ids) - id_fields, "post_tool_call 의 식별 칸이 %s 에 없다" % ids_class)
        relative, function, generic = contract.TOOL_RESULT_ERROR_TYPE
        observer = [node for node in ast.walk(self.tree(self.root / relative))
                    if isinstance(node, ast.FunctionDef) and node.name == function]
        self.assertTrue(observer, "%s 에 %s 가 없다" % (relative, function))
        self.assertIn(generic, {node.value for node in ast.walk(observer[0])
                                if isinstance(node, ast.Constant) and isinstance(node.value, str)},
                      "결과에서 판정한 실패의 오류 종류가 바뀌었다. fos-ctx 의 GENERIC_ERROR_TYPE 을 다시 본다")
        relative, function, text = contract.MCP_CALL_FAILED_TEXT
        source = (self.root / relative).read_text(encoding="utf-8")
        failed = [node for node in ast.walk(self.tree(self.root / relative))
                  if isinstance(node, ast.FunctionDef) and node.name == function]
        self.assertTrue(failed, "%s 에 %s 가 없다" % (relative, function))
        self.assertIn(text, ast.get_source_segment(source, failed[0]),
                      "MCP 호출 실패 글의 모양이 바뀌었다. fos-ctx 의 _PROTOCOL_ERROR_TYPES 를 다시 본다")
        relative, function, argument = contract.TOOL_DESCRIBE_NAMES_ARG
        describe = [node for node in ast.walk(self.tree(self.root / relative))
                    if isinstance(node, ast.FunctionDef) and node.name == function]
        self.assertTrue(describe, "%s 에 %s 가 없다" % (relative, function))
        self.assertIn(argument, {node.value for node in ast.walk(describe[0])
                                 if isinstance(node, ast.Constant) and isinstance(node.value, str)},
                      "tool_describe 의 인자 이름이 바뀌었다. fos-ctx 의 DESCRIBE_NAMES_ARG 를 다시 본다")
        relative, name, expected = contract.CALLER_THREAD_HOOKS
        self.assertTrue(expected <= self._string_set(relative, name),
                        "subagent_stop 이 부르는 스레드에서 돌지 않는다. 설계의 「깨우는 때」 를 다시 본다")

    def test_stdout_log_points(self):
        relative, function, attribute = contract.STDOUT_LOG_RECORD_HOME
        found = [node for node in ast.walk(self.tree(self.root / relative))
                 if isinstance(node, ast.FunctionDef) and node.name == function]
        self.assertTrue(found, "%s 에 %s 가 없다" % (relative, function))
        self.assertIn(attribute, {node.attr for node in ast.walk(found[0]) if isinstance(node, ast.Attribute)},
                      "record 에 home 을 담지 않는다. fos-ctx 의 stdout_log.profile_of 를 다시 본다")
        relative, function, handler = contract.STDOUT_LOG_HANDLER
        found = [node for node in ast.walk(self.tree(self.root / relative))
                 if isinstance(node, ast.FunctionDef) and node.name == function]
        self.assertTrue(found, "%s 에 %s 가 없다" % (relative, function))
        self.assertIn(handler, {node.attr for node in ast.walk(found[0]) if isinstance(node, ast.Attribute)},
                      "gateway 표준 출력 handler 의 타입이 바뀌었다. fos-ctx 의 stdout_log 를 다시 본다")
        for name, source in contract.STDOUT_LOG_QUIET_SOURCES.items():
            with self.subTest(logger=name):
                self.assertTrue((self.root / source).is_file(), "%s 의 소스 %s 가 없다" % (name, source))
        relative, name, phrase = contract.STDOUT_LOG_ELICITATION
        source = (self.root / relative).read_text(encoding="utf-8")
        self.assertIn('getLogger("%s")' % name, source, "elicitation 글의 로거 이름이 바뀌었다")
        self.assertIn(phrase, source)

    def handlers(self):
        """`hermes_cli` 의 경로 decorator 를 모아 `{(메서드, 경로): (처리기, 모듈)}` 로 돌려준다."""
        found = {}
        for path in sorted((self.root / "hermes_cli").rglob("*.py")):
            module = ".".join(path.relative_to(self.root).with_suffix("").parts)
            for node in ast.walk(self.tree(path)):
                if not isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
                    continue
                for decorator in node.decorator_list:
                    if (isinstance(decorator, ast.Call) and isinstance(decorator.func, ast.Attribute)
                            and decorator.func.attr in ROUTE_METHODS and decorator.args
                            and isinstance(decorator.args[0], ast.Constant)
                            and isinstance(decorator.args[0].value, str)):
                        route = (decorator.func.attr.upper(), PATH_PARAM_RE.sub("{}", decorator.args[0].value))
                        found[route] = (node, module)
        return found

    def test_routes(self):
        found = self.handlers()
        self.assertEqual(set(), contract.HERMES_ROUTES - set(found), "plugin 이 감싸는 대시보드 경로가 없어졌다")
        self.assertEqual(set(), contract.OWN_ROUTES & set(found), "plugin 이 직접 답하는 경로를 Hermes 가 만들었다")

    def test_handler_fields(self):
        found = self.handlers()
        for route, fields in contract.HANDLER_FIELDS.items():
            with self.subTest(route=route):
                self.assertIn(route, found)
                handler, module = found[route]
                names = set()
                for arg in handler.args.args + handler.args.kwonlyargs:
                    names.add(arg.arg)
                    if isinstance(arg.annotation, ast.Name):
                        model = self.resolve(module, arg.annotation.id)
                        if isinstance(model, ast.ClassDef):
                            names |= {item.target.id for item in model.body
                                      if isinstance(item, ast.AnnAssign) and isinstance(item.target, ast.Name)}
                self.assertEqual(set(), set(fields) - names, "처리기가 받는 칸이 바뀌었다")

    def test_revisit_signals(self):
        for (module, name), params in contract.REVISIT_SIGNALS.items():
            with self.subTest(symbol="%s.%s" % (module, name)):
                node = self.definition(module, name)
                positional, _, args = _params(node, False)
                found = tuple(arg.arg for arg in positional + list(args.kwonlyargs))
                self.assertEqual(params, found, "확장점이 바뀌었다. ADR-088 의 판정을 다시 본다")


def _create_table(text, table):
    """문자열에서 그 표의 `CREATE TABLE` 문장을 괄호 짝까지 잘라 낸다."""
    found = []
    for match in re.finditer(r"CREATE TABLE (?:IF NOT EXISTS )?%s\s*\(" % re.escape(table), text):
        depth = 0
        for index in range(match.end() - 1, len(text)):
            if text[index] == "(":
                depth += 1
            elif text[index] == ")":
                depth -= 1
                if depth == 0:
                    found.append(text[match.start():index + 1])
                    break
    return found


if __name__ == "__main__":
    unittest.main()
