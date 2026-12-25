# Permissions

Declared: `INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO`, `SET_ALARM`. `<queries>` lists launcher/home/speech intents; `QUERY_ALL_PACKAGES` is not used.

| Permission | Why | Enable | Disable |
|---|---|---|---|
| RECORD_AUDIO | Voice input while you press 🎤. No background listening. | Security tab → Grant | System app settings |
| INTERNET / ACCESS_NETWORK_STATE | Reach providers you configure; show offline state | Automatic | n/a |
| SET_ALARM | Timer tool via system clock | Automatic | n/a |
| Default launcher (optional) | Use DRAK as Home | Android settings | Choose another launcher |
| Folder access (SAF) | Project workspace | Pick a folder in the Projects tab | Revoke in the app or system |

Screen sharing: declares FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PROJECTION (Android 14+) and POST_NOTIFICATIONS (33+, optional: sharing continues with a warning if denied). Capture starts only after Android's own consent dialog. The service is not exported.

Not requested: SMS, calls, contacts, location, accessibility, all-files access.

Meetings need only network access (INTERNET). They use no microphone, screen or file permission; voice in meetings is off unless the user uses the voice features separately.
