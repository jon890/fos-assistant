-- 앞 파일이 값을 user_site_notice 와 user_purchase_reach 로 옮겼다.
ALTER TABLE app_user DROP COLUMN site_notices;
ALTER TABLE app_user DROP COLUMN purchase_reach;
