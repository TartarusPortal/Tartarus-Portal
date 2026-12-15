## Tartarus Portal 1.0.18 (TEST) 🚪🔥

نسخه‌ی تستی — منتشر عمومی نشده.

### تغییرات
- 🌐 **Masque مقاوم‌تر شد:** به‌جای یک SNI ثابت، اپ حالا چند SNI را به‌ترتیب امتحان می‌کند (chatgpt.com ، grok.com ، www.chess.com و زیر‌دامنه‌های گمنام‌ترشان). ترتیب بر اساس اپراتور است: همراه اول grok/chess اول، ایرانسل chatgpt اول.
- 🔁 **Fallback خودکار:** اول H3 با STUN opener، بعد H2، بعد SNI بعدی؛ هر تلاش فقط وقتی موفق حساب می‌شود که ترافیک واقعی (آپلود کوچک + پاسخ) از تونل رد شود، نه فقط وصل شدن ظاهری.
- 🧠 ترکیب سالم برای هر اپراتور به خاطر سپرده می‌شود و دفعه‌ی بعد اول همان امتحان می‌شود.
- 🩺 لاگ Diagnostics اپراتور، H2/H3، ‏SNI و مرحله‌ی شکست هر تلاش را نشان می‌دهد.

### What's new (test)
- Multi-SNI sequential MASQUE fallback, operator-aware order (MCI grok/chess first, Irancell chatgpt first), H3 STUN then H2 then next SNI, real-traffic success gate, last-good memory per operator, diagnostics logging.

### Credits
Based On PattNG By Patterniha • Aether by CluvexStudio • SNI-Spoofing / dialMode by Parsa (@parsa222)

📥 APK تستی arm64-v8a — روی 1.0.17 نصب می‌شود.
