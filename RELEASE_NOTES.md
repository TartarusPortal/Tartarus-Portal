## Tartarus Portal 1.0.19 (TEST) 🚪🔥

نسخه‌ی تستی — منتشر عمومی نشده.

### تغییرات
- 🌐 **Aether:** پیش‌فرض همان قبلی است (WG over MASQUE و H3 با STUN opener)؛ فقط در fallback روی MCI تلاش H2 با www.chess.com حتماً در لیست می‌ماند.
- 🔑 **خرید لایسنس:** در کارت لایسنس (قفل و فعال) خط «برای خرید کد لایسنس در تلگرام به ما پیام دهید» اضافه شد و به لینک پشتیبانی پنل وصل است.
- 🛡 **امنیت لایسنس:** مقایسه‌ی کد constant-time، محدودیت تلاش ناموفق و پاسخ یکسان برای کد نامعتبر در پنل.
- 🦊 **صفحه‌ی Foxy جدید (طرح B):** کارت حساب Firefox، کارت سهمیه با نوار سبز، جست‌وجوی لوکیشن و کارت‌های پرچم‌دار با انتخاب طلایی و دکمه‌ی بزرگ Connect. فقط ظاهر عوض شده؛ ورود، CAPTCHA، سهمیه و اتصال همان قبلی است.
- 📣 **بنر اطلاع‌رسانی:** بعد از هر آپدیت یک بار حتماً نشان داده می‌شود؛ با ضربه یا کشیدن به بالا بسته می‌شود و تا اطلاع‌رسانی یا نسخه‌ی جدید دوباره نشان داده نمی‌شود.
- ✨ **صفحه‌ی Aether جدید (طرح B):** حلقه‌ی وضعیت اتصال وسط صفحه، انتخاب لوکیشن خروجی با پرچم (Auto ، NL ، GB ، FI ، US)، انتخاب Transport به‌صورت سگمنتی (Auto ، H3 ، H2) و دکمه‌ی بزرگ Connect / Disconnect. فقط بدنه‌ی همین صفحه عوض شده؛ هدر و ناوبری پایین همان قبلی است.
- 🧭 **ترتیب تب‌ها عوض شد:** Aether ، FreeGate ، Foxy ، بعد Servers. اپ روی تب Aether باز می‌شود تا اول موتورهای رایگان دیده شوند.
- 🔐 **لایسنس روی یک دستگاه قفل می‌شود:** کد روی اولین دستگاهی که فعال شود قفل می‌شود و دستگاه دوم رد می‌شود. با Remove license قفل آزاد می‌شود و کد دوباره قابل فعال‌سازی است.
- 🌐 **Masque مقاوم‌تر:** چند SNI به‌ترتیب اپراتور امتحان می‌شود، اول H3 با STUN opener، بعد H2، بعد SNI بعدی؛ موفقیت فقط با ترافیک واقعی سنجیده می‌شود.

### What's new (test)
- New Foxy page (Account Cards, UI only) and dismissible once-per-update announcement banner (tap/swipe up).
- New Aether page (Centered Minimal): status ring, flag exit tiles, segmented transport, big connect button.
- Free-first tab order (Aether, FreeGate, Foxy, Servers), Masque landing tab.
- One-device license lock with Remove-to-reactivate and panel reset.
- Multi-SNI sequential MASQUE fallback with real-traffic success gate.

### Credits
Based On PattNG By Patterniha • Aether by CluvexStudio • SNI-Spoofing / dialMode by Parsa (@parsa222)

📥 APK تستی arm64-v8a — روی 1.0.17 نصب می‌شود.
