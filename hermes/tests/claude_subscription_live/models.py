"""고정 버전의 실제 Claude Code 에서 로그인 없이 모델 목록을 읽어 모양이 바뀌지 않았는지 본다.

PATH 의 `claude` 를 쓴다. 모델 요청을 보내지 않으므로 네트워크를 끊고 돌려도 된다. 읽은 목록을 Markdown 으로 낸다.
Claude Code 의 버전을 올리는 PR 이 목록을 읽지 못하는 버전이면 여기서 실패한다.
"""

import json
from pathlib import Path
import sys
from types import ModuleType

HERMES = Path(__file__).resolve().parents[2]


def main():
    package = ModuleType("live_models")
    package.__path__ = [str(HERMES / "plugins/dashboard-profile-api")]
    sys.modules[package.__name__] = package
    from live_models import claude_code_models as reader

    declaration = json.loads((HERMES / "model-providers/claude-subscription/provider.json").read_text(encoding="utf-8"))
    executable = reader._executable()
    if executable is None:
        sys.exit("PATH 에 claude 가 없다")
    models, version = reader.read(executable[0], declaration["modelIdPattern"])
    if version is None:
        sys.exit("답에 Claude Code 의 버전이 없다")
    # 강도 칸의 이름이 바뀌면 모든 모델이 "강도 없음" 으로 읽힌다. 읽기는 성공하므로 여기서 잡는다.
    if not any(model["efforts"] for model in models):
        sys.exit("강도를 받는 모델이 하나도 없다")
    print("### Claude Code %s 의 모델\n\n| 모델 | 강도 |\n| --- | --- |" % version)
    for model in models:
        print("| `%s` | %s |" % (model["id"], ", ".join(model["efforts"]) or "없음"))


if __name__ == "__main__":
    main()
