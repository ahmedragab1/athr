# أثر — مصحف بالتجويد والتفاسير

تطبيق أندرويد (Java) لقراءة المصحف بالتجويد الملوّن دائما، مع ستة تفاسير.
كل البيانات مضمّنة داخل التطبيق: لا يحتاج إنترنت للقراءة ولا للتفسير.

---

## ١. ما تغيّر عن نسخة Kotlin

| البند | قبل | الآن |
|---|---|---|
| اللغة | Kotlin + Jetpack Compose | Java + XML layouts |
| الملفات | ١٩ ملف Kotlin | **ملف Java واحد**: `MainActivity.java` |
| قاعدة البيانات | Room (٦ جداول) | `SQLiteOpenHelper` كصنف متداخل داخل `MainActivity` |
| الواجهة | Compose | `RecyclerView` + `BottomNavigationView` + `BottomSheetDialog` |
| الخط | Compose `FontFamily` | `ResourcesCompat.getFont` على نفس ملف الخط |
| التلوين | `AnnotatedString` + `SpanStyle` | `SpannableString` + `ForegroundColorSpan` |
| الحزمة | `com.ahmed.quran` | `com.athr` |
| اسم التطبيق | المصحف | أثر |

ما لم يتغيّر: **البيانات كما هي بالحرف**. نفس `assets/seed/*.jsonl.gz`، ونفس
حزم التفاسير الست التي تُضاف إلى `assets/tafsir/` (غير مضمّنة في ملف التسليم)، ونفس خط KFGQPC، ونفس سكربتات التحضير
في `tools/`، ونفس ملفات الترخيص في `LICENSES/`. لم يُعَد توليد أي حرف من
النص أو التجويد.

الشاشات المضافة في هذه النسخة: الرئيسية (بطاقة متابعة القراءة + آية اليوم +
شبكة ٨ اختصارات + شريط سفلي بأربعة عناصر)، والمصحف، وقائمة السور، والقراءة،
والتفسير، والعلامات، وعن التطبيق.

---

## ٢. الفتح والبناء

المشروع مُهيّأ لـ**AndroidIDE على الهاتف** (AGP 8.2.2، Gradle 8.5، JDK 17،
compileSdk 34، ملفات بناء Groovy). الخطوات الكاملة بالعربية، وإعدادات الـJDK
والـSDK، وحلول أخطاء البناء الأولى في ملف **`README-AndroidIDE.md`**.

باختصار: فك الضغط، ثم في AndroidIDE اختر **Open existing project** وحدّد مجلد
`athr` (الذي فيه `settings.gradle`)، واختر JDK 17، ثم **Quick run**. الناتج في
`app/build/outputs/apk/debug/app-debug.apk`.

ولمن يفتحه في Android Studio: افتح مجلد `athr` كما هو، واختر Gradle JDK 17،
ثم Run. الإصدارات أقدم من نسخة Studio لكنها تعمل.

## ٣. أين ماذا

```
athr/
├── app/src/main/java/com/athr/MainActivity.java   كل الكود
├── app/src/main/res/
│   ├── layout/      activity_main, screen_home, screen_list, screen_reader,
│   │                item_sura, item_ayah, item_tile, dialog_tafsir, screen_about, view_loading
│   ├── drawable/    الأيقونات والخلفيات (bg_badge, bg_tile, bg_header, ...)
│   ├── menu/        bottom_nav.xml
│   ├── color/       bottom_nav_tint.xml
│   ├── values/      colors, themes, strings, ids
│   └── font/        uthmanic_hafs.ttf
├── app/src/main/assets/
│   ├── seed/*.jsonl.gz            السور والآيات (نص + مقاطع التجويد) والألوان ومصادر التفسير
│   └── tafsir/<source>/<sura>.jsonl.gz   ٦٨٤ حزمة تفسير
├── tools/           download_sources.py و prepare_data.py (لم تتغير)
└── LICENSES/        تراخيص النص والخط والتفاسير
```

داخل `MainActivity.java`، كل شيء أصناف متداخلة ساكنة: `DbHelper` (قاعدة
البيانات والبذرة والاستعلامات)، `Ayah`، `Sura`، `TajweedClass`،
`TafsirSource`، `ReadingState`، `Bookmark`، `Row`، `RowAdapter`، `AyahAdapter`،
`Tajweed` (بناء `SpannableString` من المقاطع)، وواجهة `AyahActions`.

---

## ٤. كيف يعمل التلوين الآن

- لكل آية عمود `tajweed` فيه مقاطع غير متداخلة بالشكل `start,end,class;...`
  وفهارسها بوحدات **code point** لا UTF-16.
- `Tajweed.codePointIndexMap()` يحوّل الفهارس مرة واحدة، ثم
  `ForegroundColorSpan` لكل مقطع على النص الأصلي. النص لا يُعدّل ولا يُطبَّع.
- لا يوجد أي زر لإلغاء التلوين: التلوين دائم، وهذا ما طلبته.
- الألوان تُقرأ من جدول `tajweed_class` (١٧ لونا) وتُعرض في شريط المفتاح أعلى
  شاشة القراءة.

## ٥. ما لم يُبنَ بعد

التنقل بالجزء والحزب والصفحة، خريطة صفحات المصحف ٦٠٤ صفحة، الصوت والتزامن مع
التلاوة، أسباب النزول، معاني الكلمات، البحث، المواقيت، الإعدادات. كل زر من هذه
يعرض «قريبًا» ولا يتصرف بصمت.

## ٦. الترخيص لكل أصل

| الأصل | الترخيص | الملف |
|---|---|---|
| كود هذا المشروع | MIT | — |
| النص والتجويد والبيانات | CC BY 4.0 (quran-ws) | `LICENSES/quran-ws-*.txt`, `LICENSES/CC-BY-4.0.txt` |
| الخط | إذن مجمع الملك فهد: مجاني في البرامج | `LICENSES/kfgqpc-font.txt` |
| التفاسير الستة | نصوص لأصحابها | `LICENSES/tafsir.txt` |

شاشة «عن التطبيق» تعرض هذه النسب داخل التطبيق.

---

## ٧. صفحة المصحف (تحديث)

القراءة الآن بصفحات المصحف: ٦٠٤ صفحة، ١٥ سطرا في الصفحة، كل سطر مضبوط بعرض
الصفحة (justificationMode inter_word على أندرويد ٨ وأحدث). فواصل الأسطر مأخوذة
من `line_starts` في `mushaf-hafs.json` (أسطر المصحف المطبوعة)، وكل سورة تبدأ
على صفحة تأخذ موضعين: اسم السورة ثم البسملة.

- رأس الصفحة: الجزء يمينا واسم السورة يسارا. التذييل: رقم الصفحة في الوسط،
  ومعاينتا الآية السابقة والتالية على الجانبين (تفتحان الصفحة المجاورة).
- التمرير الأفقي أو أسهم التذييل ينقل بين الصفحات، وموضع القراءة يحفظ الصفحة.
- الضغط على أي آية يفتح شيت خياراتها: تفسير، استماع، حفظ، نسخ، مشاركة، علامة.
- التلوين بالتجويد كما هو، ورقم الآية يرسم داخل النص في نهاية كل آية.
- القراءة النصية المتصلة أزيلت: الصفحة حلت مكانها.

بيانات الصفحات تُبنى بـ `python3 tools/prepare_data.py` وتُخزَّن في
`app/src/main/assets/seed/pages.jsonl.gz` وفي جدول `page`.

**حدود معروفة:** الصفحتان ١ و٢ فيهما أسطر نص أقل من ١٥ لأن المصحف المطبوع
يكتبهما بخط أكبر (الصفحة ١: ٧ أسطر، الصفحة ٢: ٦ أسطر)، وكذلك الصفحات التي
تبدأ فيها سورة جديدة (١٣ سطرا للنص + سطران للاسم والبسملة). هذه هي فواصل
الطبعة نفسها، لا خطأ في التخطيط.
