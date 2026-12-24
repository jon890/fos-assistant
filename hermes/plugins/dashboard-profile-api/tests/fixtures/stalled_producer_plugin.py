"""제품의 준비 제한(15초)은 그대로 두고 준비를 그보다 늦춘 `producer_plugin_http.py` 다."""

import untimed_prepare

untimed_prepare.run("producer_plugin_http.py", delay=15.5, untimed=False)
