# أثر على AndroidIDE — دليل البناء على الهاتف

هذا المشروع مُهيّأ ليُبنى داخل **AndroidIDE** على الهاتف، لا في Android Studio.
لم يتغيّر أي سطر من كود التطبيق ولا من البيانات؛ التغيير كله في ملفات البناء.

---

## ١. ما يدعمه AndroidIDE (آخر إصدار 2.7.1-beta)

| البند | الحد |
|---|---|
| إصدار أندرويد على الجهاز | 8.0 أو أحدث (API 26) |
| المعماريات | arm64-v8a و armeabi-v7a و x86_64 |
| الذاكرة الحرة | ١٫٥ – ٢ جيجابايت على الأقل |
| المساحة | ٤ جيجابايت على الأقل |
| AGP | من 7.2.0 إلى **8.2.x** |
| Gradle | حتى **8.5** |
| JDK | 11 أو 17 أو 21، والافتراضي **17** |
| Kotlin / Compose / KSP | غير مدعومة (لا يوجد Language Server للكوتلن) |
| NDK | غير مدعوم |
| viewBinding / dataBinding | غير مدعومين في تحليل المحرر |

المشروع Java فقط، بلا Compose ولا KSP ولا معالجات تعليقات، فهو داخل الحدود الآمنة
تماما. لا شيء فيه يحتاج تنزيلا إلى إصدار أقدم.

## ٢. ما تغيّر في ملفات البناء

| البند | قبل | الآن | السبب |
|---|---|---|---|
| AGP | 8.7.3 | **8.2.2** | 8.7.3 خارج مدى AndroidIDE |
| Gradle | 8.9 | **8.5** | آخر إصدار يختبره AndroidIDE |
| compileSdk / targetSdk | 35 | **34** | AGP 8.2 لا يبني على 35 |
| minSdk | 24 | 24 | كما هو |
| Java | 17 | **17** | JDK المضمّن في AndroidIDE |
| صيغة ملفات البناء | Kotlin DSL (`.kts`) | **Groovy** (`build.gradle`) | لا يحتاج تجميع سكربتات كوتلن على الهاتف |
| viewBinding / dataBinding | معطّلان | معطّلان صراحة | لا تحليل لأصناف يولّدها AGP |
| ذاكرة Gradle | 3072m | **1536m** | النظام يقتل الـdaemon على الهاتف |
| `org.gradle.parallel` | true | **false** | وحدة واحدة، والذاكرة أضيق |
| مكان `interface AyahActions` | متداخلة داخل `MainActivity` | **أعلى الملف نفسه** | Java لا يسمح لصنف أن ينفّذ واجهة متداخلة داخله؛ بقي الملف واحدا |

### ٢.١ إصلاحان في الشيفرة (لازمان للبناء والتشغيل)

1. **`interface AyahActions`** كانت متداخلة داخل `MainActivity`، وJava لا تسمح لصنف أن
   ينفّذ واجهة متداخلة داخله (`cannot find symbol`). نُقلت إلى أعلى الملف نفسه، فبقي
   المشروع ملف Java واحدا كما هو.
2. **قراءة الأصول المضغوطة**: أدوات البناء (aapt2) تفكّ ضغط أي أصل ينتهي بـ`.gz`
   وتحذف اللاحقة داخل الـAPK، فيصبح `assets/seed/ayahs.jsonl.gz` باسم
   `assets/seed/ayahs.jsonl` غير مضغوط. لذلك `openGzip()` الآن يجرّب المضغوط أولا ثم
   يقرأ الاسم نفسه بدون `.gz`. هذا ينطبق على حزم التفاسير أيضا حين تُضاف.

الاعتماديات بقيت كما هي: `appcompat 1.7.0` و `material 1.12.0` و `recyclerview 1.3.2`،
وكلها متوافقة مع `compileSdk 34`. سمة `Theme.Material3.*` آمنة هنا: هي موارد عادية
يرفعها aapt2، ولا علاقة لها بـAGP.

## ٣. قبل أول بناء (مرة واحدة)

1. ثبّت AndroidIDE من صفحة الإصدارات على GitHub أو من F-Droid.
   لا تخلط بين نسخة GitHub ونسخة F-Droid: التوقيعان مختلفان ولن تُثبَّت إحداهما فوق الأخرى.
2. افتح طرفية AndroidIDE وشغّل:

```
cd && pkg upg && idesetup -c
```

3. تأكد من JDK:

```
java -version
```

يجب أن يظهر `openjdk version "17..."`. لو ظهر 11 أو 21 فغيّره من
**Preferences ← Build & Run ← JDK version** واختر **17**، ثم أعد تشغيل التطبيق.

4. ثبّت منصة 34 وأدوات البناء 34 (مرة واحدة، نحو ١٠٠ ميجابايت):

```
sdkmanager "platforms;android-34" "build-tools;34.0.0"
sdkmanager --licenses
```

لو لم يعرف الأمر `sdkmanager`، استعمله بمساره:

```
$HOME/android-sdk/cmdline-tools/latest/bin/sdkmanager "platforms;android-34" "build-tools;34.0.0"
```

## ٤. الاستيراد

1. فك ضغط `athr.zip` في مجلد على ذاكرة الهاتف، مثل `Download/athr`.
2. من الشاشة الرئيسية في AndroidIDE: **Open existing project**.
3. اختر المجلد `athr` نفسه (الذي فيه `settings.gradle`)، لا المجلد الذي فوقه.
4. انتظر المزامنة. أول مرة تنزّل Gradle 8.5 والاعتماديات: من ١٠ إلى ١٥ دقيقة
   على واي فاي جيد. اسحب شريط البناء من الأسفل لترى التقدّم.

## ٥. البناء والتثبيت

- اضغط زر **Quick run** في الشريط العلوي (يشغّل `assembleDebug` ثم يعرض التثبيت).
- أول مرة سيطلب AndroidIDE صلاحية «تثبيت تطبيقات غير معروفة»: امنحها.
- ملف الـAPK بعد البناء:

```
app/build/outputs/apk/debug/app-debug.apk
```

- أول تشغيل للتطبيق: شاشة «جارٍ تجهيز المصحف» لثانية أو ثانيتين، ثم الرئيسية.
- التطبيق نفسه يعمل على أندرويد 7.0 (API 24) وأحدث، أما AndroidIDE فيحتاج 8.0.

## ٦. إذا فشل البناء

| ما تراه | السبب | الحل |
|---|---|---|
| `SDK location not found` | لا يجد AGP مسار الـSDK | أنشئ ملف `local.properties` في جذر المشروع بسطر واحد: `sdk.dir=/data/data/com.itsaky.androidide/files/home/android-sdk` |
| `Failed to find target with hash string 'android-34'` | منصة 34 غير مثبتة | `sdkmanager "platforms;android-34" "build-tools;34.0.0"` |
| رسالة عن التراخيص (`licences have not been accepted`) | التراخيص غير مقبولة | `sdkmanager --licenses` ثم `y` لكل بند |
| `invalid source release: 17` أو `Unsupported class file major version` | JDK المختار ليس 17 | Preferences ← Build & Run ← JDK version ← 17، ثم أعد تشغيل AndroidIDE |
| البناء يتوقف فجأة بلا رسالة، أو يُقتل التطبيق | الذاكرة | في `gradle.properties` اجعل `org.gradle.jvmargs=-Xmx1024m -XX:MaxMetaspaceSize=384m`، أغلق التطبيقات الأخرى، أعد تشغيل AndroidIDE |
| `Could not download gradle-8.5-bin.zip` | الشبكة | أعد المحاولة على واي فاي؛ لا تغيّر رابط التوزيع في `gradle-wrapper.properties` |
| خطأ من `aapt2` أو من الموارد | كاش قديم أو نسخة aapt2 | **Build ← Clean**، ثم `rm -rf $HOME/.gradle/caches` وأعد البناء. لا تضف `android.aapt2Version` ولا أي تجاوز لـaapt2: AndroidIDE يوفّر نسخته المضبوطة للهاتف |
| المحرر يضع خطوطا حمراء على `R` أو على أصناف لا تراها | محلل Java في AndroidIDE لا يقرأ ما يولّده AGP وقت البناء | تجاهلها. البناء نفسه سليم |
| البناء الأول بطيء جدا | طبيعي: تنزيل Gradle والاعتماديات | اتركه يكمل، والبناء الثاني أسرع بكثير |

لو تكرر الفشل، أرسل آخر ٤٠ سطرا من نافذة Build output؛ فيها السطر الذي يحدد السبب.

## ٧. حزم التفاسير

حزم التفاسير الست **غير مضمّنة** في هذا الملف، وهي تُضاف لاحقا في:

```
app/src/main/assets/tafsir/<source>/<sura>.jsonl.gz
```

بدونها يبنى التطبيق ويعمل، ويعرض في شاشة التفسير «لا يوجد نص لهذا المصدر عند هذه الآية.»
بعد إضافة الحزم أعد البناء فقط؛ لا يلزم تغيير أي ملف.

## ٨. ملاحظة عن عمر الأداة

AndroidIDE متوقف عن التطوير، وآخر إصداراته 2.7.1-beta. لذلك ثُبِّت المشروع على
AGP 8.2.2 وGradle 8.5 لا على الأحدث: هذا آخر ما بُني واختُبر عليه. لو انتقل المشروع
يوما إلى Android Studio، فكل ما يلزم هو رفع `AGP` و`Gradle` و`compileSdk` في
`build.gradle` و`app/build.gradle`؛ لا شيء في الكود أو الموارد يعتمد على الإصدار القديم.
