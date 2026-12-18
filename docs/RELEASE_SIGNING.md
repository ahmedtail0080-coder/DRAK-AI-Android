# توقيع نسخة Release (يحتاج مفتاحك أنت)

**الحالة الحالية: BLOCKED.** لا يوجد مفتاح توقيع (keystore) خاص بالمالك في المستودع ولن أنشئه ولن أخمّن كلمات مروره. النسخة المتاحة حاليًا هي **Debug** موقّعة بمفتاح التصحيح (للتجربة فقط).

## الخطوات (مرة واحدة)
1. أنشئ مفتاحًا على جهازك (احتفظ به وبكلمات مروره في مكان آمن؛ فقدانه يعني عدم القدرة على تحديث التطبيق فوق النسخة المثبّتة):
   `keytool -genkeypair -v -keystore release.jks -alias drak -keyalg RSA -keysize 4096 -validity 10000`
2. حوّله إلى base64: `base64 -w0 release.jks`
3. في GitHub: Settings ← Secrets and variables ← Actions ← New repository secret، وأضف:
   - `DRAKAI_KEYSTORE_B64` (ناتج الخطوة 2)
   - `DRAKAI_KEYSTORE_PASSWORD`
   - `DRAKAI_KEY_ALIAS` (مثل `drak`)
   - `DRAKAI_KEY_PASSWORD`
4. شغّل workflow باسم **DRAK AI release** يدويًا (Actions ← Run workflow). سيبني APK موقّعًا ويتحقق من التوقيع ويحسب SHA-256 ويرفعه كـ artifact.

لا ترسل هذه القيم في المحادثة ولا تضعها في المستودع. إن لم تُضَف الأسرار يتوقف الـ workflow برسالة `RELEASE SIGNING BLOCKED` ولا يُنتج APK.
