"""준비 제한을 늘리고 준비마다 제품 제한보다 오래 걸리게 한 `producer_plugin_http.py` 다."""

import untimed_prepare

untimed_prepare.run("producer_plugin_http.py", delay=2.2)
