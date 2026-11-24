-- The Android app (contracts/native.md): its sessions and its push devices.
-- Both CHECKs are the column constraints migration 000618 created, under their generated names.

ALTER TABLE sessions DROP CONSTRAINT sessions_client_check;
ALTER TABLE sessions ADD CONSTRAINT sessions_client_check CHECK (client IN ('web', 'desktop', 'ios', 'android'));

ALTER TABLE push_devices DROP CONSTRAINT push_devices_platform_check;
ALTER TABLE push_devices ADD CONSTRAINT push_devices_platform_check CHECK (platform IN ('ios', 'android'));
