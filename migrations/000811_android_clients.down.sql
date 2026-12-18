-- Android sessions cannot exist under the narrower checks: they are signed out (their push
-- devices go with them), then the checks return to what 000618 created.
DELETE FROM sessions WHERE client = 'android';
DELETE FROM push_devices WHERE platform = 'android';

ALTER TABLE push_devices DROP CONSTRAINT IF EXISTS push_devices_platform_check;
ALTER TABLE push_devices ADD CONSTRAINT push_devices_platform_check CHECK (platform IN ('ios'));

ALTER TABLE sessions DROP CONSTRAINT IF EXISTS sessions_client_check;
ALTER TABLE sessions ADD CONSTRAINT sessions_client_check CHECK (client IN ('web', 'desktop', 'ios'));
