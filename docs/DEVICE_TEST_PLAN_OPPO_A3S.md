# Manual test plan — OPPO A3s (Android 8.1, 2 GB)

Record PASS/FAIL/NOT TESTED beside each line. Emulator results do not count for these.

1. Install over the previous build (no uninstall): data (conversations, memory, settings) still there.
2. Home/chat/meeting: five sections; Dahrooga visible on Home, Chat and Meeting Room; touch → smile; floating, head tilt, eyes drift, irregular blink.
3. Type a message with the keyboard open: send button visible; double-tap sends once; with no internet the text comes back to the box.
4. Mic: tap 🎤 → in-app bar "دحروجة تستمع" (no Google dialog); partial text; "تم" → text appears in the box, NOT sent; "إلغاء"; retry after an error; deny permission once → Arabic explanation; airplane mode → Arabic error.
5. Leave the app while listening → microphone stops (status-bar mic indicator gone).
6. Spoken replies: with an Arabic voice installed they are on by default; 🔇 turns them off; "جرّب الصوت" speaks; ⏹ stops at once; with no Arabic voice the reason and install steps are shown and the text reply is still there. Note whether Android reports Egyptian or generic Arabic (DRAK must say exactly that).
7. Mouth: moves only while sound plays; stops when sound stops; a text-only answer (voice off) never moves the mouth.
8. Face tracking (opt-in, الإعدادات → دحروجة): enable and grant CAMERA permission. With Lite OFF, check the visible indicator "📷 تتبّع الوجه شغّال" and move left/right while Dahrooga is visible in Home, Chat and Meeting Room — do the pupils follow the right way in all three? Move to another section where Dahrooga is not visible, turn on the Vision camera, leave the app / press Home, enable Lite, then turn the option off; each case must stop gaze tracking and release the front camera. Confirm no picture is saved or sent. Record accuracy, CPU/RAM, battery and heat; report any mirrored direction.
9. Meeting room: Dahrooga visible before/during/after; participant refresh says it is local; voice note about the OpenAI key.
10. Diagnostics: refresh report shows time; update check shows result or reason.
11. Camera/vision: capture, preview, send to a vision provider only after confirming (needs your own provider/key — never paste keys in chat).
12. Performance: with Lite off/on, 10 minutes in chat — memory (Settings → Developer options → Running services), battery drop, heat, UI smoothness.
13. Press every visible button once and note any that does nothing (see BUTTON_AUDIT.md).
