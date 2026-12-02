"""배포한 플러그인 설치본을 셸에 읽기 전용으로 붙인다."""

import os
import pathlib
import stat

from .sandbox_paths import SANDBOX_RESERVED_PATHS, _sandbox_path_ok, _sandbox_paths_overlap


CONNECTOR_AGENT_ROOT_ENV = "FOS_ASSISTANT_CONNECTOR_AGENT_ROOT"
PLUGIN_ROOT_ENV = "CLAUDE_PLUGIN_ROOT"
DIRECTORY_FLAGS = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW


def _connector_agent_root() -> str:
    return os.environ.get(CONNECTOR_AGENT_ROOT_ENV, "").strip()


def _sandbox_connector_roots_ok(root: str, workspace: str, attachment: str, attachment_agent: str,
                                output: str | None, skill: str | None, skill_agent: str | None) -> bool:
    protected = (workspace, attachment, attachment_agent, output, skill, skill_agent, *SANDBOX_RESERVED_PATHS)
    targets = (root, _connector_agent_root())
    return _sandbox_path_ok(root) and not any(
        _sandbox_paths_overlap(target, path)
        for target in targets if _sandbox_path_ok(target)
        for path in protected if path is not None
    )


def _verify_tree(directory: int) -> None:
    with os.scandir(directory) as entries:
        for entry in entries:
            mode = entry.stat(follow_symlinks=False).st_mode
            if stat.S_ISDIR(mode):
                child = os.open(entry.name, DIRECTORY_FLAGS, dir_fd=directory)
                try:
                    _verify_tree(child)
                finally:
                    os.close(child)
            elif not stat.S_ISREG(mode):
                raise ValueError("플러그인 설치본에 링크 또는 특수 파일이 있다")


def _verify_installation(root: pathlib.Path) -> None:
    from .connector_vault import _vault_dir
    from .connector_vault_key import VAULT_KEY_FILE_ENV

    key_file = os.environ.get(VAULT_KEY_FILE_ENV, "").strip()
    private_paths = [_vault_dir()]
    if key_file:
        private_paths.append(pathlib.Path(key_file).absolute())
    if any(path.is_relative_to(root) or path.resolve().is_relative_to(root) for path in private_paths):
        raise ValueError("플러그인 설치본 아래에 연결 보관 디렉터리 또는 key 파일이 있다")

    directory = os.open("/", DIRECTORY_FLAGS)
    try:
        for component in root.parts[1:]:
            child = os.open(component, DIRECTORY_FLAGS, dir_fd=directory)
            os.close(directory)
            directory = child
        _verify_tree(directory)
    finally:
        os.close(directory)


def _requires_plugin_root(manifest: dict) -> bool:
    return any(PLUGIN_ROOT_ENV in required for required in (manifest.get("agent_skills") or {}).values())


def _sandbox_connector_mount(host_root: str | None, bound, env: dict) -> str | None:
    """붙인 플러그인의 요구를 보고 복사한 정책 env 를 보정한다."""
    from .connector_manifest import _connector_manifest, _connector_roots

    manifests = {plugin: _connector_manifest(plugin) for plugin in bound}
    requested = [plugin for plugin, manifest in manifests.items() if manifest is not None and _requires_plugin_root(manifest)]
    # 새 정책에서는 읽지 못한 바인딩도 설치본 요구를 확인할 수 없으므로 정책 env 로 우회하지 않는다.
    if len(requested) > 1 or (host_root is not None and any(manifest is None for manifest in manifests.values())):
        env.pop(PLUGIN_ROOT_ENV, None)
        return None
    if host_root is None or not requested:
        return None
    env.pop(PLUGIN_ROOT_ENV, None)
    agent_root = _connector_agent_root()
    if not _sandbox_path_ok(agent_root):
        return None
    plugin = requested[0]
    root = _connector_roots().get(plugin, {}).get("root")
    if root != pathlib.Path(agent_root) / plugin:
        return None
    try:
        _verify_installation(root)
    except (OSError, ValueError, RuntimeError):
        return None
    env[PLUGIN_ROOT_ENV] = str(root)
    return "%s/%s:%s" % (host_root, plugin, root)


def _sandbox_connector_settings(policy: dict, settings: dict, bound) -> tuple[list, dict]:
    mounts = policy["read_only_mounts"] + settings["read_only_mounts"]
    env = dict(settings["env"])
    mount = _sandbox_connector_mount(policy.get("connector_root"), bound, env)
    if mount is not None:
        # 전환 중 같은 대상에 남은 옛 마운트와 Docker 의 대상 충돌을 피한다.
        target = env[PLUGIN_ROOT_ENV]
        mounts = [item for item in mounts if item.split(":")[1] != target] + [mount]
    return mounts, env


def _sandbox_binding_terminal(profile_dir: pathlib.Path, config: dict, owner: str | None, bound, *, requires_plugin_root: bool = False) -> dict:
    from .sandbox import SandboxAttachmentError, _sandbox_policy, _sandbox_profile_settings, _sandbox_terminal

    terminal = config.get("terminal")
    if owner is None or not isinstance(terminal, dict) or terminal.get("backend") != "docker":
        return config
    policy = _sandbox_policy()
    profile = profile_dir.name
    if policy is None or _sandbox_profile_settings(policy, profile) is None:
        return config
    try:
        return {**config, "terminal": _sandbox_terminal(policy, profile, owner, bound=bound)}
    except SandboxAttachmentError:
        if requires_plugin_root and policy.get("connector_root") is not None:
            raise
        # 첨부 검사에 실패하면 기존 셸을 유지한다. 일반 플러그인의 붙이기와 떼기는 계속한다.
        return config
