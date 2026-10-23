# Enterprise Finance Platform — project foundation

أساس تقني لمنصة مؤسسية باستخدام Java 21 وSpring Boot 3 وMaven ببنية **Modular Monolith**، ويشمل identity وcustomer وسير KYC أولياً. لا يحتوي على وظائف مصرفية أو مالية أو واجهة مستخدم أو موفر خارجي حي؛ عقود الفحص وOCR والتحقق الرسمي غير مهيأة افتراضياً.

## المتطلبات

- JDK 21.
- Docker Engine مع Docker Compose v2 (الأمر `docker compose`) لتشغيل PostgreSQL محلياً.
- اتصال بالإنترنت في التشغيل الأول لتنزيل Maven عبر الـWrapper وصور PostgreSQL واعتماديات Maven.

لا حاجة إلى تثبيت Maven مسبقاً؛ استخدم `./mvnw` على Linux/macOS أو `mvnw.cmd` على Windows.

## Profiles وإعدادات قواعد البيانات

الإعدادات المشتركة موجودة في `application.yml`، وتُفصل إعدادات كل بيئة في `application-dev.yml` و`application-test.yml` و`application-prod.yml`. عند عدم تحديد Profile صراحةً، يكون `dev` هو الافتراضي. تحديد `SPRING_PROFILES_ACTIVE=prod` يفعّل إعداد الإنتاج فقط ولا يحمّل إعداد التطوير.

يقرأ التطبيق `DATABASE_URL` و`DATABASE_USERNAME` و`DATABASE_PASSWORD` من البيئة في `dev` و`prod`. لدى `dev` عنوان واسم قاعدة محليان افتراضيان فقط، لكن كلمة المرور مطلوبة في البيئة؛ أما `prod` فتتطلب المتغيرات الثلاثة دون أي قيمة احتياطية، ويفشل بدء التطبيق إذا غاب أحدها. وفّرها من مدير أسرار بيئتك، ولا تضعها في ملفات Git.

يستخدم Profile `test` قاعدة PostgreSQL منفصلة بعنوان ثابت `localhost:5433/platform_test`، بكلمة مرور `TEST_DATABASE_PASSWORD` وحجم Docker مستقل؛ ويرفض التطبيق عنواناً آخر في هذا الملف التعريفي لحماية الاختبارات من قواعد الإنتاج. اختبارات التطبيق والرسائل تختار `test` صراحةً. أما `prod` فيبقي Flyway معطلاً افتراضياً في هذه المرحلة.

## تشغيل التطوير المحلي

من جذر المشروع، أدخل كلمة مرور محلية غير إنتاجية مرة واحدة في موجه مخفي، ثم شغّل PostgreSQL والتطبيق. لا تكتب القيمة في ملف متعقب:

```bash
read -rsp 'Local development PostgreSQL password: ' POSTGRES_PASSWORD
printf '\n'
export POSTGRES_PASSWORD
export DATABASE_PASSWORD="$POSTGRES_PASSWORD"
export DATABASE_URL='jdbc:postgresql://localhost:5432/platform_dev'
export DATABASE_USERNAME='platform_dev'
export SPRING_PROFILES_ACTIVE=dev

docker compose up -d postgres
docker compose ps
./mvnw spring-boot:run
```

يستمع التطبيق افتراضياً على `http://localhost:8080`. فحص الصحة: `http://localhost:8080/actuator/health`. أوقف التطبيق بـ`Ctrl+C`، ثم أوقف قاعدة البيانات مع الاحتفاظ ببيانات حجم Docker عبر `docker compose down`. ولحذف بيانات قاعدة التطوير أيضاً استخدم `docker compose down -v`.

## الاختبار

```bash
read -rsp 'Isolated test PostgreSQL password: ' TEST_DATABASE_PASSWORD
printf '\n'
export TEST_DATABASE_PASSWORD
docker compose up -d postgres-test
docker compose ps postgres-test
SPRING_PROFILES_ACTIVE=test ./mvnw clean verify
```

تعمل الترحيلات واختبارات التكامل على قاعدة الاختبار المنفصلة فقط، ولا تستخدم قاعدة التطوير أو الإنتاج. أبقِ `TEST_DATABASE_PASSWORD` في البيئة المحلية أو مدير الأسرار، ولا تضفه إلى ملفات المشروع.

## ترحيلات PostgreSQL باستخدام Flyway

تُحفظ ملفات SQL في `src/main/resources/db/migration` وتُسمّى بالنمط `V<version>__<description>.sql`؛ مثلاً `V2__add_example_index.sql`. أنشئ ملفاً جديداً لكل تغيير، ولا تعدّل ملف ترحيل سبق تطبيقه. Flyway يسجل التطبيقات في `flyway_schema_history` ويتخطى الإصدارات المسجلة عند إعادة تشغيل التطبيق. الترحيلات مفعلة تلقائياً في `dev` و`test` فقط. يضيف V1 جدول التحقق التقني، ثم مخططات الهوية والجلسات وMFA والعملاء وKYC، ويضيف V10 سجل التدقيق المركزي وترحيل السجلات التاريخية؛ لا توجد حسابات أو أرصدة أو تحويلات. Hibernate مضبوط على `ddl-auto=validate` للتحقق من تطابق الـEntities مع المخطط دون إنشاء الجداول أو تعديلها.

بعد تشغيل قاعدة البيئة المطلوبة، يبدأ التطبيق ويرحل المخطط تلقائياً:

```bash
# التطوير: شغّل خدمة postgres واضبط DATABASE_PASSWORD كما في قسم التطوير
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run

# الاختبار: شغّل postgres-test واضبط TEST_DATABASE_PASSWORD كما في قسم الاختبار
SPRING_PROFILES_ACTIVE=test ./mvnw spring-boot:run
```

تحقق من سجل الإصدارات والجدول التقني باستخدام عميل PostgreSQL متصل بقاعدة البيئة:

```sql
SELECT version, script, success FROM flyway_schema_history ORDER BY installed_rank;
SELECT to_regclass('public.platform_migration_probe');
```

يجب أن تظهر الإصدارات `1` إلى `10` بحالة نجاح، وأن تكون جداول `platform_migration_probe` و`identity_users` و`customer_profiles` و`individual_customer_details` و`company_customer_details` و`kyc_cases` و`kyc_documents` و`audit_events` و`SPRING_SESSION` موجودة. تحتفظ جداول التدقيق القديمة كسجل مصدر تاريخي؛ ينسخ V10 محتواها إلى الجدول المركزي وتكتب التطبيق الأحداث الجديدة فيه فقط. في الإنتاج يظل Flyway معطلاً عند إقلاع التطبيق، لذلك يجب تطبيق الترحيلات الجديدة عبر مسار ترحيل مضبوط قبل نشر الإصدار. عند فشل ترحيل في `dev` أو `test` يفشل بدء التطبيق بوضوح.

## الوصول إلى البيانات والمعاملات

يستخدم المشروع `spring-boot-starter-data-jpa` وSpring Data repositories لوحدتي identity وcustomer وجدول التحقق التقني، وتستخدم وحدة KYC `JdbcTemplate` لاستعلامات سير العمل وسجلاته. لا توجد كيانات أو جداول مصرفية. لا تعدّل المخطط عبر Hibernate: الإعداد المشترك `spring.jpa.hibernate.ddl-auto=validate`، و`spring.jpa.open-in-view=false`.

اجعل حدود المعاملة في خدمة حالة الاستخدام لا في Controller: ابدأ الكتابة بـ`@Transactional`، واستخدم `@Transactional(readOnly = true)` لعمليات القراءة فقط. معاملات Spring الافتراضية `REQUIRED` تسمح لعدة استدعاءات Repository بالانضمام إلى معاملة حالة الاستخدام. لا تمسك استثناءات قاعدة البيانات داخل المعاملة ولا تواصل العمل بعدها؛ دعها تصعد كي يحدث rollback عند الفشل.

اختبارات JPA تستخدم قاعدة `platform_test` المعزولة في Profile `test`، وتتحقق من الحفظ والقراءة ومن rollback عند استثناء داخل المعاملة. لا توجّه اختبارات التكامل إلى `DATABASE_URL`. يتحول `DataAccessException` في API إلى رمز `DATA_ACCESS_ERROR` ورسالة عامة مترجمة؛ لا تُعاد تفاصيل SQL أو قاعدة البيانات للعميل ولا تُسجل.

## وحدة الهوية وسياسة الوصول

تقع كيانات الهوية في `com.example.platform.identity.domain`، ومنطق الاستخدام في `identity.application`، ومستودعات JPA في `identity.persistence`، وواجهات المصادقة في `identity.api`، وسياسة الحماية في `identity.authentication`. يملك المستخدم معرف UUID داخلياً ومعرف دخول وحالة `PENDING_ACTIVATION` أولية. تنشأ كلمة المرور عبر `IdentityDirectoryService.provisionPendingUser` وتُخزن كتجزئة BCrypt فقط؛ لا يوجد تسجيل ذاتي، ولا يفعّل الإنشاء الحساب، ولا تُسند أدوار افتراضية.

الأدوار (`identity_roles`) والصلاحيات (`identity_permissions`) منفصلة، وتربطهما جداول علاقات مستقلة بالمستخدم والدور. يضيف V2 جداول الهوية، ويضيف V3 معرف الدخول وهاش كلمة المرور إلى السجلات دون حذفها، وينشئ V4 جداول Spring Session JDBC، ويضيف V5 جداول MFA، ويضيف V6 سجل تدقيق التفويض، ويضيف V7 دورة حياة المستخدم، ويضيف V8 ملفات العملاء، ويضيف V9 نموذج KYC، ثم يرحّل V10 أحداث الهوية ودورة الحياة وKYC التاريخية إلى `audit_events`. لا تتغير الترحيلات السابقة، ولا تنشأ جداول حسابات أو أرصدة أو تحويلات.

تستخدم المصادقة Spring Security `DaoAuthenticationProvider` وBCrypt بقوة افتراضية 12 (`IDENTITY_BCRYPT_STRENGTH`). خدمة `IdentityUserDetailsService` هي خدمة المستخدم الوحيدة المسجلة؛ لا ينشئ التطبيق حساباً افتراضياً أو كلمة مرور مولدة. الدخول متاح فقط عندما تكون حالة المستخدم `ACTIVE`؛ وتُرفض حسابات `PENDING_ACTIVATION` و`SUSPENDED` و`CLOSED`. يحصل المستخدم على authority للدور بصيغة `ROLE_<CODE>` وعلى الصلاحيات الفردية برمزها؛ توجد وحدتا customer وKYC، ولا توجد مسارات أو سجلات مالية.


### التفويض المركزي وسجل التدقيق

يفرض `@EnableMethodSecurity` و`@PreAuthorize` صلاحيات على مستوى خدمات الهوية، إضافةً إلى حراسة المسارات. تشمل الصلاحيات `identity:read` و`identity:users:create` و`identity:users:activate` و`identity:users:status:manage` و`identity:roles:create` و`identity:roles:assign` و`identity:permissions:create` و`identity:permissions:assign`. لا تكفي أسماء الأدوار وحدها للتفويض؛ تستعمل المسارات والخدمات authority فردية مطلوبة. لا ينشئ التطبيق حساباً إدارياً أو صلاحية تلقائياً.

تمنع السياسة إسناد الدور إلى الفاعل نفسه أو تعديل صلاحيات دور مُسنَد إليه. كما لا يمكن إسناد دور إلى مستخدم آخر إلا إذا كان الفاعل يملك جميع صلاحياته، ولا يمكن منح دور صلاحيةً جديدة إلا إذا كان الفاعل يملك تلك الصلاحية مسبقاً. بذلك لا يستطيع مشغّل بصلاحية إسناد محدودة رفع امتيازه مباشرةً أو عبر تفويض إلى مستخدم آخر. يجب أن يمر إعداد أول فاعل مخوّل عبر إجراء تهيئة تشغيلي مضبوط خارج التطبيق؛ لا يوفّر هذا الأساس تجاوزاً أو bootstrap افتراضياً.

تكتب تغييرات التفويض الناجحة إلى خدمة التدقيق المركزية داخل المعاملة نفسها: إنشاء المستخدم أو الدور أو الصلاحية، التفعيل، إسناد دور، ومنح صلاحية. يضيف V10 جدول `audit_events` وينقل إليه تاريخ V6/V7 وKYC في V9 دون تعديل أي ترحيل سابق. تفاصيل API والبحث والحماية وسياسة الاحتفاظ موضحة في قسم [سجل التدقيق المركزي](#سجل-التدقيق-المركزي).

### دورة حياة المستخدم

الحالات هي `PENDING_ACTIVATION` و`ACTIVE` و`SUSPENDED` و`CLOSED`. الانتقالات المسموحة: `PENDING_ACTIVATION → ACTIVE/SUSPENDED/CLOSED`، و`ACTIVE → SUSPENDED/CLOSED`، و`SUSPENDED → ACTIVE/CLOSED`. الحالة `CLOSED` نهائية، والانتقال إلى الحالة نفسها مرفوض. اختبارات المجال تمرّ على كل أزواج الحالات الـ16، وتتحقق من قبول الانتقالات السبعة المسموحة ورفض البقية.

تغيير الحالة الإداري يتم عبر `PATCH /api/identity/users/{userId}/status` مع صلاحية `identity:users:status:manage`، وجسم مثل:

```json
{"newStatus":"SUSPENDED","reason":"SECURITY_CONCERN"}
```

`reason` رمز من `ADMINISTRATIVE_REVIEW` أو `SECURITY_CONCERN` أو `USER_REQUEST` أو `POLICY_VIOLATION`؛ لا يقبل التطبيق ملاحظات نصية حرة في سجل التدقيق تجنباً لتخزين أسرار أو بيانات حساسة. التفعيل باستخدام `IdentityDirectoryService.activateUser` يتطلب `identity:users:activate`. كل تغيير يقفل صف المستخدم ويُنفّذ داخل معاملة، ويرفض تغيير الفاعل لحالته بنفسه. عند الانتقال إلى `SUSPENDED` أو `CLOSED` تُبطل جميع جلسات Spring Session JDBC المرتبطة بمعرف الدخول في المعاملة نفسها.

مثل بقية الطلبات التي تغيّر الحالة، يتطلب `PATCH` كوكي الجلسة ورمز CSRF صالحاً من `GET /api/auth/csrf`:

```http
PATCH /api/identity/users/<user-uuid>/status
Cookie: SESSION=<session-cookie>
X-CSRF-TOKEN: <csrf-token>
Content-Type: application/json

{"newStatus":"SUSPENDED","reason":"SECURITY_CONCERN"}
```

يسجل `audit_events` معرف الفاعل والهدف والحالة السابقة والجديدة ورمز السبب ووقت قاعدة البيانات ومعرف الطلب والارتباط. يتراجع تغيير الحالة وإبطال الجلسات إذا تعذر حفظ حدث التدقيق. يعيد الانتقال غير المسموح استجابة HTTP `409` بالرمز `IDENTITY_STATUS_TRANSITION_INVALID` ورسالة مترجمة؛ ويرد المسار المحمي بـ`403` عند نقص الصلاحية. ينشئ `V7__formalize_identity_user_lifecycle.sql` جدول التدقيق ويحوّل قيم الحالة القديمة إلى الأسماء الجديدة دون تعديل V1–V6.

## وحدة ملفات العملاء الأساسية

الوحدة `com.example.platform.customer` مستقلة منطقياً عن `identity`. يخزن `customer_profiles` البيانات المشتركة (معرف UUID، نوع الملف، الحالة، وتاريخا الإنشاء والتحديث) ويربط كل ملف بمستخدم دخول واحد عبر `identity_user_id` FK فريد. تبقى بيانات المصادقة وكلمات المرور في جداول identity فقط. تفاصيل الفرد في `individual_customer_details` (الاسم الأول واسم العائلة)، وتفاصيل الشركة في `company_customer_details` (الاسم القانوني والاسم المعروض الاختياري). لا تجمع هذه المرحلة رقم هوية وطني أو رقم سجل تجاري ولا تجري أي تحقق قانوني؛ `DRAFT` هي حالة تشغيلية أولية فقط وليست إثبات اعتماد أو KYC.

الإنشاء يربط الملف بالحساب النشط المصادق الحالي ولا يقبل `identityUserId` من العميل:

```http
POST /api/customers/individuals
Cookie: SESSION=<session-cookie>
X-CSRF-TOKEN: <csrf-token>
Content-Type: application/json

{"givenName":"اسم اختباري","familyName":"عميل اصطناعي"}
```

وللشركة يستخدم `POST /api/customers/companies` مع `{"legalName":"شركة اختبار اصطناعية","displayName":"اسم معروض"}`. يمكن قراءة الملف عبر `GET /api/customers/{profileId}`، وتحديث الأسماء عبر `PUT /api/customers/{profileId}/individual` أو `/company` بحسب نوع الملف. جميع عمليات الكتابة تتطلب CSRF والتحقق من Bean Validation، ولا توجد واجهة قائمة عامة للعملاء.

تعتمد السياسة على authorities فردية لا تُمنح تلقائياً: الإنشاء `customer:create:own`، والقراءة والتحديث للمالك `customer:read:own` و`customer:update:own`. يمكن منح وصول موظف إلى أي ملف عبر `customer:read:any` أو `customer:update:any` فقط بإسناد صريح للصلاحية. يفحص النظام المالك على مستوى الخدمة؛ محاولة استخدام معرف عميل آخر تُرفض بـ403 ولا تكشف محتوى الملف. ينشئ Flyway V8 الجداول فقط دون أي حساب مصرفي أو رصيد أو حركة مالية.

أخطاء التفويض على مستوى الخدمة تستخدم البنية الموحدة: HTTP `403`، الرمز الثابت `FORBIDDEN`، ورسالة `error.security.forbidden` بالعربية أو الإنجليزية حسب `Accept-Language`، مع معرّف تتبع. لا تعيد الاستجابة سبباً داخلياً أو تفاصيل الصلاحيات المحمية. تصلح مقارنة معرفَي الفاعل والمنشئ كنقطة سياسة لإضافة فصل منشئ العملية عن معتمدها مستقبلاً؛ لا ينشئ هذا التغيير معاملات أو تدفق موافقة.

تُخزّن الجلسات في PostgreSQL عبر Spring Session JDBC، ويُبطل الخروج الجلسة من المخزن. مدة الخمول الافتراضية 30 دقيقة، ويمكن ضبطها عبر `IDENTITY_SESSION_TIMEOUT` (مثلاً `15m`). كوكي `SESSION` تكون `HttpOnly` و`SameSite=Strict`، وتُفعّل `Secure` تلقائياً في Profile `prod`؛ لا تجعلها غير آمنة في الإنتاج. لا يستخدم التطبيق JWT.

**حماية CSRF مفعّلة على كل الطلبات المغيّرة للحالة، بما فيها POST وPATCH والدخول والخروج وMFA.** يبدأ عميل API بطلب `GET /api/auth/csrf` ويحفظ كوكي `SESSION`، ثم يعيد `token` في الرأس المحدد بـ`headerName` مع كل طلب محمي. رمز CSRF ليس كلمة مرور أو رمز مصادقة؛ لا تسجله أو تشاركه. يسجل الدخول عبر `POST /api/auth/login` بحقول `loginId` و`password`، والخروج عبر `POST /api/auth/logout` مع كوكي الجلسة ورمز CSRF نفسيهما. استجابة الدخول لا تعيد كلمة المرور أو تجزئتها أو معرف الجلسة. رسائل فشل المصادقة عامة ومترجمة، فلا تميز بين معرف غير موجود وكلمة مرور خاطئة.

حد المحاولات افتراضياً 5 محاولات لكل عنوان مصدر في الدقيقة، قابل للضبط بواسطة `LOGIN_RATE_LIMIT_MAX_ATTEMPTS` و`LOGIN_RATE_LIMIT_WINDOW`؛ لا تُقفل الحسابات. تستخدم عمليات MFA الإعداد نفسه مع مساحة أسماء مستقلة. التتبع محلي لكل عملية ومحدود بعدد عناوين (`LOGIN_RATE_LIMIT_MAX_TRACKED_CLIENTS`)، لذلك يلزم حد مشترك عند بوابة موثوقة عند تشغيل عدة نسخ. لا تُثق برؤوس العميل `X-Forwarded-For` تلقائياً.

تسلسل العميل:

```http
GET /api/auth/csrf
```

يحفظ العميل كوكي `SESSION` ورمز CSRF المعاد في JSON. ثم يرسل:

```http
POST /api/auth/login
Cookie: SESSION=<session-cookie>
X-CSRF-TOKEN: <csrf-token>
Content-Type: application/json

{"loginId":"<provisioned-login-id>","password":"<entered-securely>"}
```

استخدم الطريقة نفسها لإرسال `POST /api/auth/logout` مع كوكي الجلسة ورمز CSRF. لا تضع بيانات دخول حقيقية في أمثلة أو ملفات Git أو سجل الطرفية. حالات الرفض تستخدم `INVALID_CREDENTIALS` برسالة عامة (401)، و`LOGIN_RATE_LIMITED` (429)، ورسائل عربية/إنجليزية حسب `Accept-Language`. أخطاء MFA تستخدم `MFA_INVALID_CHALLENGE` (401)، و`MFA_INVALID_ENROLLMENT_CODE` (400)، و`MFA_ALREADY_ENABLED` (409)، و`MFA_ENCRYPTION_UNAVAILABLE` (503)، و`MFA_RATE_LIMITED` (429).

## المصادقة متعددة العوامل (TOTP)

يدعم التطبيق TOTP عبر مكتبة `otp-java` المتوافقة مع RFC 6238. القيم الحالية 6 أرقام، فترة 30 ثانية، ونافذة انحراف لا تتجاوز خطوة زمنية واحدة؛ لا يُقبل عداد سبق استخدامه. MFA اختياري افتراضياً ولا يعطّل تدفق كلمة المرور للمستخدم غير المسجل لديه عامل. يمكن فرضه على الجميع أو على أدوار محددة بواسطة:

```bash
MFA_REQUIRED_FOR_ALL=true
# أو قائمة رموز الأدوار الموجودة، مفصولة بفواصل:
MFA_REQUIRED_ROLES=REPORT_READER,ANOTHER_EXISTING_ROLE
```

لا يُنشئ التطبيق أدواراً أو حسابات إدارية افتراضية. إذا كان MFA مطلوباً ولم يكن للمستخدم عامل مفعل، يعيد `POST /api/auth/login` حالة `202` مع `MFA_ENROLLMENT_REQUIRED`، وتكون الجلسة مقيدة بمساري بدء التسجيل والتأكيد فقط. بعد إثبات رمز TOTP يصبح الوصول الكامل ممكناً. وإذا كان العامل مفعلًا، يعيد الدخول `202` مع `challengeId` عشوائي محدود الصلاحية ولا يحفظ مصادقة كاملة في الجلسة بعد:

```json
{"challengeId":"<random-challenge-id>","expiresAt":"<expiry-instant>"}
```

ابدأ التسجيل المصدّق عبر `POST /api/auth/mfa/enrollment/start` مع كوكي الجلسة ورمز CSRF. يعيد هذا الطلب السر ورابط `otpauth` مرة واحدة ووقت انتهاء التسجيل؛ الاستجابة تحمل `Cache-Control: no-store`. أدخل السر في تطبيق TOTP موثوق يختاره المستخدم، ولا تسجل الاستجابة أو تخزنها. ثبّت العامل عبر `POST /api/auth/mfa/enrollment/confirm`:

```json
{"code":"<six-digit-code>"}
```

لا يتحول العامل من `PENDING` إلى `ENABLED` إلا بعد قبول الرمز ضمن النافذة الزمنية، والتسجيل pending ينتهي افتراضياً خلال 10 دقائق (`MFA_ENROLLMENT_PENDING_TTL`). تعرض استجابة النجاح عشرة رموز استرداد مرة واحدة؛ خزّنها خارج التطبيق في مكان آمن، إذ لا توجد واجهة لاسترجاع النص الأصلي لاحقاً. يعيد العميل رمز TOTP أو رمز استرداد في `POST /api/auth/mfa/verify` مع معرف التحدي:

```json
{"challengeId":"<random-challenge-id>","code":"<six-digit-code-or-recovery-code>"}
```

كل رمز استرداد عشوائي أحادي الاستخدام؛ يخزن التطبيق SHA-256 فقط ويحذف صف الرمز عند استهلاكه. كما يمنع إعادة استخدام عداد TOTP ذريّاً في PostgreSQL، حتى مع الطلبات المتزامنة. تطابق أخطاء MFA النمط الموحد لاستجابات API وتترجم حسب `Accept-Language`؛ لا تتضمن الرمز أو السر أو تفاصيل الاستثناء.

### مفاتيح تشفير أسرار TOTP

تُشفّر الأسرار المخزنة بـAES-256-GCM، وnonce عشوائي وAAD مرتبط بمعرف المستخدم. لا يوجد مفتاح افتراضي أو مفتاح في Git. زوّد التطبيق بمفتاح 32 بايت عبر مدير أسرار خارجي إلى `MFA_ENCRYPTION_KEYRING` و`MFA_ENCRYPTION_ACTIVE_KEY_ID`؛ الصيغة هي `key-id=<base64-key>`، وتفصل المفاتيح القديمة بفاصلة منقوطة:

```text
MFA_ENCRYPTION_ACTIVE_KEY_ID=<active-key-id>
MFA_ENCRYPTION_KEYRING=<active-key-id>=<base64-32-byte-key>[;<old-key-id>=<base64-old-key>]
```

هذه صيغة توثيقية لا تحتوي مفتاحاً صالحاً. أنشئ المفتاح أو استورده عبر مدير أسرار أو أداة مؤسسية لا تعرض قيمته ولا تكتبه في مخرجات الطرفية؛ لا تضفه إلى ملف Git أو سجل الأوامر. يحتفظ ciphertext بمعرف المفتاح لدعم فك القيم القديمة أثناء تدوير المفاتيح. يجب إبقاء المفاتيح السابقة في مدير الأسرار إلى أن تُدوّر بياناتها وتتحقق منها؛ لا تنفذ المنصة حالياً إعادة تشفير جماعية تلقائية. إذا غاب المفتاح أو تعذر فك السر، يفشل التحقق مغلقاً ولا يتحول إلى دخول بكلمة المرور فقط.

الافتراضي لا يفرض MFA (`MFA_REQUIRED_FOR_ALL=false` و`MFA_REQUIRED_ROLES` فارغ). في الإنتاج زوّد المفاتيح من Vault/KMS أو مدير الأسرار المؤسسي، واستخدم HTTPS وSecure cookies. تسجيل أحداث MFA يحتوي نوع الحدث ومعرف المستخدم الداخلي فقط؛ لا يسجل TOTP أو recovery code أو السر. حد محاولات MFA مشترك مع حد الدخول لكل عنوان ضمن العملية، ويحتاج بوابة/مخزناً مشتركاً عند تشغيل عدة نسخ.

## وحدة KYC والتحقق من المستندات

الوحدة `com.example.platform.kyc` منفصلة منطقياً عن identity وcustomer. يربط `kyc_cases` ملف العميل وحساب مقدم الطلب بمفاتيح أجنبية؛ ولا يدمج بيانات الدخول مع الملف ولا ينشئ حساباً مصرفياً أو رصيداً. حالات الطلب هي `DRAFT` و`SUBMITTED` و`APPROVED` و`REJECTED` و`NEEDS_RESUBMISSION`، وحالات المستند هي `UPLOADED` و`PROCESSING` و`PENDING_REVIEW` و`VERIFIED` و`REJECTED` و`NEEDS_RESUBMISSION`. تُفرض الانتقالات في domain وتُختبر لكل زوج حالات.

يتضمن كتالوج V9 الأولي الأنواع `EGYPTIAN_NATIONAL_ID_FRONT` و`EGYPTIAN_NATIONAL_ID_BACK` و`PASSPORT` للأفراد، و`COMPANY_REGISTRATION` للشركات، و`PROOF_OF_ADDRESS` لكليهما. أنواع MIME المسموحة مبدئياً PDF وJPEG وPNG؛ الحد الافتراضي 10 MiB لكل مستند، و15 MiB لوثيقة تسجيل الشركة. ينفذ النظام فحصاً لتوقيع الملف لا لامتداده أو قيمة MIME التي يرسلها المتصفح فقط، ويتجاهل اسم الملف الأصلي ويخزن إصداراً متزايداً لكل نوع مستند. أضف الأنواع والقواعد عبر migrations جديدة إلى `kyc_document_types` وجداول MIME والحقول المطلوبة والاتساق؛ لا تعدّل V9 بعد تطبيقه. حد طلب multipart الافتراضي `KYC_HTTP_MAX_REQUEST_SIZE=16MB` وحد الملف العام `KYC_HTTP_MAX_FILE_SIZE=15MB`، ويمكن ضبطهما بالمتغيرات الموضحة في `application.yml`.

### دورة المستندات والمراجعة البشرية

ابدأ بملف عميل نشط، ثم أنشئ حالة وارفع ملفاً مشفرّاً:

```http
POST /api/kyc/cases
Cookie: SESSION=<session-cookie>
X-CSRF-TOKEN: <csrf-token>
Content-Type: application/json

{"customerProfileId":"<customer-profile-uuid>"}
```

ثم ارفع المستند باستخدام multipart (`file` و`documentTypeCode`):

```http
POST /api/kyc/cases/<case-uuid>/documents?documentTypeCode=PASSPORT
Cookie: SESSION=<session-cookie>
X-CSRF-TOKEN: <csrf-token>
Content-Type: multipart/form-data
```

يجب تشغيل `/api/kyc/documents/{documentId}/process` قبل إرسال الحالة عبر `/api/kyc/cases/{caseId}/submit`. لا تُرسل الحالة حتى تعالج أحدث نسخة من كل مستند؛ وتبقى الطلبات الإضافية مفتوحة إلى أن يقدم النوع المطلوب. يستطيع المالك قراءة حالة ملفه ومحتواه فقط بصلاحيات `kyc:case:read:own` و`kyc:documents:read:own`، ويمتلك صلاحيات منفصلة للإنشاء والرفع والمعالجة والإرسال. تتطلب عمليات الموظفين authorities فردية مثل `kyc:review:read` و`kyc:document:review` و`kyc:document:request` و`kyc:decision:approve` و`kyc:verification:trigger` أو صلاحيات `:any` للقراءة. لا تُسند صلاحية تلقائياً؛ يفرض `KycAuthorizationPolicy` الملكية ويرفض المراجعة الذاتية.

تظل توصية المراجع منفصلة عن قرار المعتمد الثاني: يرسل المراجع `VERIFIED` أو `REJECTED` أو `NEEDS_RESUBMISSION` مع سبب مضبوط (`IMAGE_UNREADABLE` أو `REQUIRED_INFORMATION_MISSING` أو `DOCUMENT_EXPIRED` أو `INFORMATION_MISMATCH` أو `OTHER`) عبر `/api/kyc/documents/{documentId}/review-recommendations`؛ ثم يعتمد مستخدم آخر عبر `/api/kyc/reviews/{reviewId}/approve` أو يرفض التوصية عبر `/decline`. لا يستطيع مقدم الطلب أو المراجع نفسه اعتماد القرار. لا تنتقل الحالة إلى `APPROVED` إلا بعد اعتماد مستقل لكل أحدث المستندات وعدم وجود طلبات مفتوحة. رفض المستند أو طلب نسخة أحدث ينقل الحالة إلى `NEEDS_RESUBMISSION`، وتظل النسخ السابقة محفوظة كسجل تدقيقي.

تسجل أحداث KYC في `audit_events` المركزي مع الفاعل والحالة السابقة والجديدة والسبب الرمزي ومعرفات الحالة/المستند والارتباط، ولا تخزن وصفاً حراً أو محتوى مستند. تسجل بيانات OCR المشفرة فقط في `kyc_document_extraction_results.encrypted_fields`، وتحتوي نتائج القواعد على رموز النتائج لا قيم الحقول. تُفلتر استجابة OCR إلى قائمة الحقول المسموح بها لكل نوع؛ لا تخزن أو تعرض حقولاً إضافية من موفر قابل للاستبدال. قواعد الحقول المطلوبة والصلاحية والاتساق هي إشارات مساعدة فقط، وليست إثباتاً قانونياً أو مصدراً رسمياً للحقيقة.

افتراضياً لا يوجد موفر ماسح برمجيات ضارة حي؛ يعيد الماسح غير المهيأ `UNAVAILABLE` ويظل المستند في `PROCESSING` حتى يتوفر فحص نظيف. لا يشغل النظام OCR قبل نتيجة malware نظيفة. موفر OCR الافتراضي يعيد `NO_OCR_PROVIDER/UNAVAILABLE`، وموفر التحقق الرسمي يعيد `NOT_CONFIGURED`؛ لا يتم إرسال الملفات إلى خدمة خارجية في التهيئة الحالية، ولا ينتج أي من هذه النتائج موافقة تلقائية. يتوفر `SyntheticMarkerDocumentExtractionProvider` فقط عند تفعيل Spring profile الاختياري `kyc-demo`؛ وهو ليس OCR، ويقرأ حقولاً اصطناعية فقط عند وجود علامة `EFP-SYNTHETIC-KYC-DEMO-V1` وقيم تبدأ بـ`Synthetic`، ويتجاهل المعرفات غير المدعومة. مثال حمولة تجريبية:

```text
EFP-SYNTHETIC-KYC-DEMO-V1
full_name=Synthetic Sample Applicant
expiry_date=2099-12-31
```

لا تستخدم profile التجريبي في الإنتاج أو مع مستندات حقيقية؛ والماسح الافتراضي يظل fail-closed حتى لو فُعّل. يجب حقن تطبيقات موثوقة لهذه الواجهات قبل تشغيل سير المستندات، ومراجعة معالجة البيانات والاتصال الخارجي. يبقى القرار النهائي بشرياً ويتطلب فصل المراجع عن المعتمد.

### التخزين والتشفير

تُشفّر المستندات وحقول OCR بـAES-256-GCM وnonce عشوائي، وتُخزن الملفات خارج قاعدة البيانات في مسار خاص خارج web root وباسم UUID مولد عشوائياً، دون حفظ اسم الملف الأصلي أو إرجاع storage key أو بصمة SHA-256 عبر API. يضبط المسار بـ`KYC_STORAGE_PATH` (الافتراضي `/var/lib/enterprise-finance-platform/kyc-private`) والمفتاح بـ`KYC_STORAGE_ENCRYPTION_KEY_BASE64` من مدير أسرار خارجي؛ يجب أن يكون المفتاح 32 بايت بصيغة Base64. لا يوجد مفتاح افتراضي في إعدادات التشغيل. غياب المفتاح أو تعذر التخزين يوقف الرفع برسالة عامة 503. خزّن المسار على قرص خاص بصلاحيات النظام المناسبة، لا تضبطه داخل مجلد موارد الويب، واستخدم HTTPS ونسخاً احتياطية مشفرة. يحتوي `application-test.yml` مفتاحاً اصطناعياً للاختبارات فقط؛ لا تعِد استخدامه.

المسارات محمية بجلسة Spring Security وCSRF، وتعود الأخطاء إلى بنية API الموحدة برسائل عربية/إنجليزية وtrace ID. تنزيل الملف يفرض `Cache-Control: no-store` و`X-Content-Type-Options: nosniff` واسم تنزيل ثابتاً لا يكشف الاسم الأصلي.

## تشغيل الإنتاج

لا يُفعّل Profile الإنتاج إلا باختيار صريح. قبل التشغيل، زوّد العملية بمتغيرات `DATABASE_URL` و`DATABASE_USERNAME` و`DATABASE_PASSWORD` من إعدادات البيئة أو مدير الأسرار، دون تخزينها في المستودع:

```bash
export SPRING_PROFILES_ACTIVE=prod
# مرّر DATABASE_URL وDATABASE_USERNAME وDATABASE_PASSWORD من مدير الأسرار
./mvnw spring-boot:run
```

إذا لم تتوفر متغيرات الاتصال المطلوبة فسيفشل بدء التطبيق بدلاً من الرجوع إلى إعدادات تطوير أو بيانات اعتماد افتراضية.

## اللغات والرسائل

اللغة الافتراضية هي الإنجليزية (`en`). يختار التطبيق اللغة من ترويسة الطلب `Accept-Language` باستخدام `AcceptHeaderLocaleResolver`، واللغتان المدعومتان حالياً هما الإنجليزية (`en`) والعربية (`ar`). لا حاجة إلى معامل لغة في عنوان URL؛ أرسل الترويسة مع أي مسار يعيد رسالة محلية:

```bash
curl -H 'Accept-Language: en' http://localhost:8080/<localized-endpoint>
curl -H 'Accept-Language: ar' http://localhost:8080/<localized-endpoint>
```

`<localized-endpoint>` موضع توضيحي: لا يضيف هذا الأساس مساراً عاماً للرسائل. عند إضافة مسار يعيد رسالة، احقن `MessageSource` واستخدم رمز الرسالة بدلاً من كتابة نص المستخدم داخل الشيفرة. مثلاً:

```java
messageSource.getMessage("app.greeting", null, LocaleContextHolder.getLocale());
```

لإضافة رسالة، أضف الرمز والقيمة المقابلة في الملفين `src/main/resources/messages_en.properties` و`src/main/resources/messages_ar.properties`، مع إبقاء الرمز متطابقاً في كليهما. الملفات مقروءة بترميز UTF-8.

## استجابات أخطاء API

يعالج `@RestControllerAdvice` أخطاء API ببنية JSON ثابتة: `timestamp` و`status` و`code` و`message` و`traceId`. تتغير `message` حسب `Accept-Language`، بينما تبقى رموز الأخطاء ثابتة. ينشئ التطبيق معرّف UUID لكل طلب، ويعيده أيضاً في رأس `X-Trace-Id` لربط الخطأ بسجل الخادم. لا تُعاد تفاصيل الاستثناء أو المكدس البرمجي للعميل.

### إضافة قواعد تحقق إلى طلب API

استخدم قيود Jakarta Bean Validation القياسية فقط عندما يناسب معناها الحقل، ثم ضع `@Valid` على جسم الطلب. أضف `@Validated` إلى الصنف عند الحاجة إلى التحقق من معاملات الطرق أو قيود المجموعات. مثال توضيحي لإضافة قواعد إلى DTO مستقبلي، وليس endpoint أعمال موجوداً:

```java
public record ExampleRequest(
        @NotNull String requiredCode,
        @NotBlank @Size(max = 80) String displayLabel,
        @Email String notificationAddress) {}

@PostMapping("/example")
ResponseEntity<Void> create(@Valid @RequestBody ExampleRequest request) {
    return ResponseEntity.accepted().build();
}
```

ترجع المخالفة `VALIDATION_ERROR` والرسالة العامة المترجمة من `messages_en.properties` أو `messages_ar.properties` بحسب `Accept-Language`. لا تُضمّن قيم الحقول أو تفاصيل القيد في الرد أو السجل؛ أضف رسالة عامة مترجمة فقط عند الحاجة. لا تُعامل قيود الشكل أو الصيغة كإثبات لصحة مالية أو قانونية.

مثال خطأ تحقق (400)، والرسالة الإنجليزية هي الافتراضية:

```json
{
  "timestamp": "2026-10-23T06:55:00Z",
  "status": 400,
  "code": "VALIDATION_ERROR",
  "message": "One or more request fields are invalid.",
  "traceId": "e62cb3a7-1c0a-4f4e-9819-3a71a49eac17"
}
```

مثال مورد غير موجود (404) عند إرسال `Accept-Language: ar`:

```json
{
  "timestamp": "2026-10-23T06:55:00Z",
  "status": 404,
  "code": "RESOURCE_NOT_FOUND",
  "message": "المورد المطلوب غير موجود.",
  "traceId": "e62cb3a7-1c0a-4f4e-9819-3a71a49eac17"
}
```

رموز الأخطاء الحالية هي `VALIDATION_ERROR` للمدخلات غير الصالحة، و`RESOURCE_NOT_FOUND` للمورد الغائب، و`INVALID_REQUEST` للطلب غير الصحيح، و`METHOD_NOT_ALLOWED` لطريقة HTTP غير المدعومة، و`UNSUPPORTED_MEDIA_TYPE` لنوع المحتوى غير المدعوم، و`DATA_ACCESS_ERROR` لأخطاء قاعدة البيانات، و`UNAUTHORIZED` لغياب المصادقة، و`INVALID_CREDENTIALS` لبيانات دخول غير صحيحة برسالة عامة، و`LOGIN_RATE_LIMITED` لتجاوز الحد (429)، و`FORBIDDEN` للرفض، و`INTERNAL_ERROR` للأخطاء الداخلية غير المتوقعة. عند إرسال بلاغ عن خطأ داخلي، استخدم قيمة `traceId` من الجسم أو `X-Trace-Id`؛ لا يضمّن الرد تفاصيل حساسة.

## هيكل الحزم

الموجود حالياً نقطة دخول التطبيق والتكوين الأساسي، وطبقة وصول تقنية، ووحدات `identity` و`customer` و`kyc` و`audit` مع طبقات domain/application/persistence/api المناسبة. لا توجد وظائف مالية أو استعادة كلمة مرور أو تكامل خارجي حي. تفاصيل الحدود والقرارات في [ARCHITECTURE.md](ARCHITECTURE.md).


## سجل التدقيق المركزي

تستخدم وحدات الهوية والعملاء وKYC واجهة `AuditEventService` بدلاً من الكتابة إلى مخازنها مباشرة. تحفظ `audit_events` معرف الحدث ونوعه ووقته، ونوع/معرف الفاعل (`USER` أو `SYSTEM` أو `ANONYMOUS`)، ومصدر الحدث، ومعرف الطلب (`requestId`) والارتباط (`correlationId`)، ومعرف العملية والموضوع/العلاقة، والحالة السابقة والجديدة والنتيجة ورموز السبب والنتيجة. ترحّل V10 السجلات التاريخية من جداول V6/V7/V9 إلى هذا النموذج؛ لا تعدّل أي ترحيل مطبق سابقاً.

تشمل الأحداث الجديدة تغييرات المستخدم والأدوار والصلاحيات والحالة وتسجيل الدخول/MFA، إنشاء/قراءة/تعديل ملفات العملاء، ورفع مستند KYC وفحصه وقراءته وتوصية المراجع واعتماد القرار. تُسجل عمليات المجال ضمن معاملتها، بينما تسجل محاولات المصادقة الأمنية في معاملة مستقلة. لا يوجد حقل نص حر أو payload؛ لا تُحفظ كلمات مرور أو رموز جلسات/OTP أو أسرار MFA أو مفاتيح التشفير أو محتويات المستندات أو الأسماء أو قيم OCR. يرفض نموذج الحدث القيم الحرة والرموز ذات الصيغة غير المسموحة.

قراءة الأحداث متاحة فقط عبر `GET /api/audit/events` لمستخدم يحمل الصلاحية المنفصلة `audit:events:read`؛ يسجل V10 الصلاحية في كتالوج الصلاحيات لكنه لا يسندها لأي دور تلقائياً. يقبل البحث نوع الحدث أو معرف الفاعل أو مجالاً زمنياً أو معرف ارتباط/طلب، ويلزم مرشح واحد على الأقل، ويحد المجال الزمني بـ366 يوماً والصفحة بـ100 سجل. مثال:

```http
GET /api/audit/events?eventType=IDENTITY.USER_STATUS_CHANGED&actorUserId=<user-uuid>&from=2026-10-01T00:00:00Z&to=2026-10-24T00:00:00Z&page=0&size=50
Cookie: SESSION=<session-cookie>
```

لا توجد واجهات HTTP لإنشاء أو تعديل أو حذف أو تصدير الأحداث. مستودع التطبيق يوفّر الإدراج والاستعلام فقط، وتمنع PostgreSQL تحديث/حذف الصفوف و`TRUNCATE` عبر triggers. هذا دفاع على مستوى قاعدة البيانات ضد DML العادي، وليس دليلاً مقاوماً لمسؤول قاعدة بيانات ذي امتيازات كاملة؛ لا يوجد hash-chain أو تخزين WORM خارجي في هذه المرحلة.

**الاحتفاظ والأرشفة والتصدير:** لا تُحذف الأحداث تلقائياً ولا تُطبق مدة احتفاظ اعتباطية قبل اعتماد جدول retention من الشؤون القانونية/الامتثال بحسب الولاية القضائية ونوع السجل. حتى اعتماد السياسة، تبقى الأحداث في التخزين التشغيلي ولا توجد مهمة purge أو archive أو export. بعد اعتماد المدد، يجب أرشفة النسخ المنتهية من التخزين التشغيلي إلى مخزن مشفر مستقل غير قابل للتغيير مع فصل صلاحيات الإدارة، وتسجيل أي تصدير محدد النطاق وموافق عليه؛ ويجب أن يكون التصدير مستقبلاً مشفراً ومحدوداً ومراجعاً، مع الاحتفاظ بنسخة سجل للتصدير نفسه.
