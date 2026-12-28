-- The Android app (contracts/native.md): its sessions and its push devices.
-- Both CHECKs are the column constraints migration 000618 created, under their generated names.
-- Written to run twice: the 0.4.23 prereleases applied it as 000786 and v0.4.27 as 000811, so a database
-- that comes from one of them already has both checks in this shape.

ALTER TABLE sessions DROP CONSTRAINT IF EXISTS sessions_client_check;
ALTER TABLE sessions ADD CONSTRAINT sessions_client_check CHECK (client IN ('web', 'desktop', 'ios', 'android'));

ALTER TABLE push_devices DROP CONSTRAINT IF EXISTS push_devices_platform_check;
ALTER TABLE push_devices ADD CONSTRAINT push_devices_platform_check CHECK (platform IN ('ios', 'android'));
