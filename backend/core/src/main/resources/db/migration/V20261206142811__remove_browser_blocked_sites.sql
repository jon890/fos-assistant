-- 그룹의 브라우저 사이트 차단 설정을 지운다. 다른 설정은 유지한다.
DELETE FROM group_setting WHERE setting_key = 'BROWSER_BLOCKED_SITES';
