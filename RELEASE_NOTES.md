# Release notes (debug builds)

Not a release. Debug-signed APKs from CI only (no Release signing: owner keystore needed).

New in this build: the **Meetings** tab. Create a meeting, pick participants/roles/manager, set rounds/time/budget, run it, stop it, resume it after the app was closed. A completed paid request is never sent again; a request whose outcome is unknown is shown to you and retried only if you confirm (it may repeat a charge).

Limits: with an empty price catalog cost shows as unknown; voice is not metered; no real provider and no physical device (OPPO A3s) test has been done; structured meetings are not included in the JSON backup.
