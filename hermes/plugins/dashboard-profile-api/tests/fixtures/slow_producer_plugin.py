"""제품의 준비 제한은 그대로 두고 준비마다 2.2초 늦춘 `producer_plugin_http.py` 다. 느린 컴퓨터를 흉내 낸다."""

import untimed_prepare

untimed_prepare.run("producer_plugin_http.py", delay=2.2, untimed=False)
