"""여러 테스트 폴더가 함께 쓰는 도우미(`plugin_loading.py`, `hermes_contract.py`)를 `hermes/tests/` 에서 불러오게 한다.

도우미를 쓰는 테스트가 도우미보다 먼저 import 한다. 도우미는 복사하지 않고 `hermes/tests/` 에 하나만 둔다.
"""

import pathlib
import sys


SHARED = str(pathlib.Path(__file__).resolve().parents[3] / "tests")
if SHARED not in sys.path:
    sys.path.append(SHARED)
