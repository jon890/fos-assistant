"""실제 Python 카탈로그 producer의 합성 계약 자료를 만든다. 외부 도구를 실행하지 않는다."""

import importlib
import json
import pathlib
import shutil
import sys
import tempfile
import types
from unittest import mock

REPO = pathlib.Path(__file__).resolve().parents[5]
PACKAGE = "argument_catalog_fixture"
package = types.ModuleType(PACKAGE)
package.__path__ = [str(REPO / "hermes/plugins/dashboard-profile-api")]
sys.modules[PACKAGE] = package
manifest = importlib.import_module(PACKAGE + ".connector_manifest")
catalog = {}
for name in ("gmail",):
    loaded = manifest._load_connector(name, {
        "root": REPO / "connectors" / name, "command": sys.executable, "env": {}})
    declared = json.loads((REPO / "connectors" / name / "assistant.json").read_text())
    catalog[name] = manifest._guard_manifest(loaded, declared)
with mock.patch.object(manifest, "_connector_catalog", return_value=catalog):
    produced = json.loads(manifest._connector_catalog_response().body)
serialized = json.dumps(produced, ensure_ascii=False, indent=2) + "\n"
target = REPO / "test/resources/connector-argument-catalog.json"
if "--check" in sys.argv:
    if target.read_text() != serialized:
        raise SystemExit(
            f"카탈로그 계약 자료가 실제 Python producer와 다르다. {target.relative_to(REPO)}\n"
            "저장소 루트에서 다시 만들기: python3 hermes/plugins/dashboard-profile-api/tests/fixtures/export_argument_catalog.py"
        )
else:
    target.write_text(serialized)

# 서비스 계정 없이 실제 loader와 guard를 거치는 합성 키 가림 회귀 자료다.
with tempfile.TemporaryDirectory() as temporary:
    root = pathlib.Path(temporary).resolve() / "demo-notes"
    shutil.copytree(REPO / "hermes/plugins/dashboard-profile-api/tests/fixtures/demo-connector", root)
    declared = json.loads((root / "connector.json").read_text())
    declared.update(schema=2, verify={"tool": "verify"}, tools={
        "write_note": {"risk": "WRITE", "approval": "required", "grant": False, "outbound": False,
                        "title": "합성 인자 확인", "arg_labels": {
                            "scope": "범위", "ghp_synthetic_review_key": "합성 칸"}},
        "list_scopes": {"risk": "READ"}, "verify": {"risk": "READ"}})
    (root / "connector.json").write_text(json.dumps(declared, ensure_ascii=False))
    loaded = manifest._load_connector("demo-notes", {"root": root, "command": sys.executable, "env": {"DEMO_BASE": "https://example.test"}})
    with mock.patch.object(manifest, "_connector_catalog", return_value={
            "demo-notes": manifest._guard_manifest(loaded, declared)}):
        regression = json.loads(manifest._connector_catalog_response().body)
    serialized = json.dumps(regression, ensure_ascii=False, indent=2) + "\n"
    target = REPO / "test/resources/connector-argument-masked-catalog.json"
    if "--check" in sys.argv:
        if target.read_text() != serialized:
            raise SystemExit(
                f"가림 회귀 자료가 실제 Python producer와 다르다. {target.relative_to(REPO)}\n"
                "저장소 루트에서 다시 만들기: python3 hermes/plugins/dashboard-profile-api/tests/fixtures/export_argument_catalog.py"
            )
    else:
        target.write_text(serialized)
