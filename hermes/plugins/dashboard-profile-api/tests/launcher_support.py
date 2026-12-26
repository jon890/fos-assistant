"""실행기 정의의 바인딩을 직접 만들어 대시보드 직접 실행 경로를 검사하는 준비다(docs/features/platform/user-secret-store/design.md 의 「실행기 정의」).

`ConnectorGateCase` 를 쓰는 검사는 소유 기록을 직접 쓴다. 이 도우미는 그 항목을 중계 정의나 옛 보관 파일 정의로 바꾼다.
profile `.env` 에는 칸 값이 없다.
"""

import json
import sys
import types
from unittest import mock


def use_vault_root(case, root):
    """옛 보관 파일 디렉터리를 `root` 아래로 둔다. `root` 는 만든다. 검사가 끝나면 되돌린다."""
    root.mkdir(parents=True, exist_ok=True)
    constants = types.ModuleType("hermes_constants")
    constants.get_default_hermes_root = lambda: str(root)
    patch = mock.patch.dict(sys.modules, {"hermes_constants": constants})
    patch.start()
    case.addCleanup(patch.stop)


def vault_definition_entry(case, profile, connector, vault="c1", entry=None):
    """그 profile 의 소유 기록 항목을 옛 보관 파일 정의로 바꾼다. 바뀐 항목을 돌려준다.

    옛 정의는 칸 env 를 두지 않고 보관 파일 디렉터리, key 파일, 리비전 env 를 둔 실행기 정의다. 대시보드는 그 정의를 만들지 않고
    보관 파일도 읽지 않는다. 남은 옛 정의가 값 없이 거절되는지 보려고 직접 쓴다.
    `entry` 를 주면 그 항목에서, 없으면 그 profile 의 소유 기록에서 시작한다. `config.yaml` 의 같은 서버와 이름 대응도 바꾼다.
    """
    import yaml

    plugin = case.plugin
    state_path = profile / plugin.CONNECTOR_STATE
    state = json.loads(state_path.read_text(encoding="utf-8")) if state_path.exists() else {}
    current = dict(entry if entry is not None else state[connector])
    manifest = plugin._connector_manifest(connector)
    launch = sys.modules[plugin.__name__ + ".connector.binding.launch"]
    relay = launch._relay_server(manifest, launch._launcher_inner(current["server"]), vault, "http://127.0.0.1:9/values")
    field_env = {field["env"] for field in manifest["fields"]}
    env = {name: value for name, value in relay["env"].items()
           if name not in field_env and name != launch.RELAY_VALUES_URL_ENV}
    env.update({"FOS_ASSISTANT_CONNECTOR_VAULT_DIR": str(profile / "vault"), "FOS_ASSISTANT_CONNECTOR_VAULT_KEY_FILE": "",
                "FOS_ASSISTANT_CONNECTOR_VAULT_REVISION": "0" * 64})
    current["server"] = {**relay, "env": env}
    current["vault"] = vault
    state[connector] = current
    state_path.write_text(json.dumps(state), encoding="utf-8")
    config_path = profile / "config.yaml"
    config = yaml.safe_load(config_path.read_text(encoding="utf-8")) if config_path.exists() else {}
    config = config or {}
    config.setdefault("mcp_servers", {})[current["mcp_server"]] = current["server"]
    config_path.write_text(yaml.safe_dump(config), encoding="utf-8")
    state_module = sys.modules[plugin.__name__ + ".connector_state"]
    (profile / plugin.CONNECTOR_TOOL_MAP).write_bytes(
        state_module._tool_map_bytes(state_module._connector_tool_map(state)))
    return current


def relay_entry(case, profile, connector, values_url, vault="c1"):
    """그 profile 의 소유 기록 항목을 값 받기 주소의 중계 정의로 바꾼다. 보관 파일은 쓰지 않는다. 바뀐 항목을 돌려준다.

    `config.yaml` 의 같은 서버와 이름 대응도 바꾼다(docs/features/platform/user-secret-store/design.md 의 「실행기 정의」).
    """
    import yaml

    plugin = case.plugin
    state_path = profile / plugin.CONNECTOR_STATE
    state = json.loads(state_path.read_text(encoding="utf-8"))
    current = dict(state[connector])
    manifest = plugin._connector_manifest(connector)
    launch = sys.modules[plugin.__name__ + ".connector.binding.launch"]
    current["server"] = launch._relay_server(manifest, launch._launcher_inner(current["server"]), vault, values_url)
    current["vault"] = vault
    state[connector] = current
    state_path.write_text(json.dumps(state), encoding="utf-8")
    config_path = profile / "config.yaml"
    config = (yaml.safe_load(config_path.read_text(encoding="utf-8")) if config_path.exists() else {}) or {}
    config.setdefault("mcp_servers", {})[current["mcp_server"]] = current["server"]
    config_path.write_text(yaml.safe_dump(config), encoding="utf-8")
    state_module = sys.modules[plugin.__name__ + ".connector_state"]
    (profile / plugin.CONNECTOR_TOOL_MAP).write_bytes(
        state_module._tool_map_bytes(state_module._connector_tool_map(state)))
    return current
