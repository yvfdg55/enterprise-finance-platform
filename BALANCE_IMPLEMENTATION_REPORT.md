# تقرير تنفيذ وحدة balance

## النطاق المنفذ

أُضيفت وحدة `balance` داخل المشروع القائم لقراءة الرصيد المحاسبي من الحركات المرحلة في GL/subledger، واحتساب الرصيد المتاح بعد الحجوزات السارية وحد السحب المعتمد، وإدارة حجوزات الحسابات دون بناء تحويلات أو مدفوعات.

الرصيد المحاسبي لا يُخزن في صف الحساب؛ ويُحسب ويُطابق بين دفتر العميل الفرعي وحساب التحكم في GL. الرصيد المتاح يُحتسب كالآتي:

```text
available = accounting balance + approved overdraft limit - active reservations
```

سياسة الحساب الابتدائية تمنع الرصيد السالب وحد السحب فيها صفر. لا يُقبل تغييرها إلا بموافقة workflow مطابقة. الحجز بعملة الحساب فقط، ولا يوجد تحويل أو جمع بين العملات. قفل صف الحساب وحراس PostgreSQL ينسّقان الحجوزات مع ترحيل GL. الحجز غير قابل للتعديل أو الحذف، وله انتقال نهائي وحيد من `ACTIVE` إلى `RELEASED` أو `CAPTURED` أو `EXPIRED`. يُربط `CAPTURED` بقيد مدين مرحّل مطابق، ويجب إجراء الاستهلاك ضمن المعاملة نفسها التي ترحّل القيد.

تسجل خدمة التدقيق إنشاء الحجوزات وتحريرها واستهلاكها وانتهاءها وتغيير السياسات باستخدام معرفات ورموز فقط. كما أُضيف فحص الحجوزات الفعالة قبل إغلاق الحساب. رسائل المجال متاحة بالعربية والإنجليزية.

## الملفات الرئيسية الخاصة بهذه المهمة

- `src/main/java/com/example/platform/balance/application/CustomerAccountBalanceService.java`
- `src/main/java/com/example/platform/balance/application/CustomerAccountBalancePolicyService.java`
- `src/main/java/com/example/platform/balance/application/CustomerAccountBalancePostingListener.java`
- `src/main/java/com/example/platform/balance/domain/CustomerAccountBalancePolicy.java`
- `src/main/java/com/example/platform/balance/domain/CustomerAccountBalanceReservation.java`
- `src/main/java/com/example/platform/balance/domain/CustomerAccountBalanceSnapshot.java`
- `src/main/java/com/example/platform/balance/persistence/CustomerAccountBalanceRepository.java`
- `src/main/resources/db/migration/V16__create_account_balance_reservations.sql`
- `src/test/java/com/example/platform/CustomerAccountBalanceIntegrationTests.java`
- `src/main/resources/messages_ar.properties` و`src/main/resources/messages_en.properties`
- `README.md` و`ARCHITECTURE.md`
- تكامل مع وحدة `accounts` لتسلسل ربط subledger مع فحص حد الرصيد، ومنع الإغلاق عند وجود حجز فعال.

لم تُعدّل ترحيلات سابقة ضمن هذه المهمة؛ أُضيف V16. وقد تحققت Flyway من صلاحية 16 ترحيلاً على قاعدة الاختبار.

## الاختبارات الفعلية

- اختبارات مركزة لـ`CustomerAccountBalanceIntegrationTests` و`CustomerAccountIntegrationTests` على PostgreSQL: **9 اختبارات ناجحة، دون إخفاق أو أخطاء**.
- `SPRING_PROFILES_ACTIVE=test ./mvnw -B clean verify`: **نجاح** على PostgreSQL 16.15، ونتيجة Surefire الإجمالية **132 اختباراً؛ 0 إخفاق؛ 0 أخطاء؛ 0 متخطاة**. زمن البناء المسجل 1 دقيقة و43 ثانية.
- تغطي اختبارات balance التوازن بين الرصيد المحاسبي والمتاح، الإنشاء والتحرير والاستهلاك والانتهاء، تكرار مفاتيح idempotency وتعارض payload، رفض إعادة تحرير غير المالك، موافقة تغيير السياسة، فصل العملة، التزامن بين حجزين، rollback عند عدم مطابقة قيد الاستهلاك، رفض تجاوز حد الرصيد، حواجز تعديل/حذف الحجوزات، وأحداث audit.
- `git diff --check`: ناجح. لا توجد مفاتيح ترجمة مكررة في ملفات الرسائل العربية والإنجليزية.

## المخاطر والحدود المتبقية

1. انتهـاء الحجوزات يُmaterialize عند قراءة الرصيد أو نشاط الحجز/الحساب أو استدعاء داخلي صريح؛ لا توجد مهمة مجدولة دورية في هذه المرحلة. تُستبعد الحجوزات المنتهية من معادلة الرصيد المتاح حتى قبل تحديث حالتها.
2. الاستهلاك ليس حركة مالية مستقلة ولا ينشئ قيداً؛ يلزم مستقبلاً أن تستدعيه خدمة العملية ضمن معاملة قيد GL مطابق. لم تُنشأ خدمة تحويل أو دفع.
3. السماح بالسحب السالب يظل معطلاً افتراضياً، وأي حد استثنائي يحتاج موافقة إعداد. هذا لا يثبت الملاءمة القانونية أو المحاسبية لسياسة حقيقية، ويلزم اعتماد مختصين قبل الاستخدام بأموال حقيقية.
4. لا يوجد تحويل عملات، ولا يجوز جمع أرصدة بعملات مختلفة.
5. قيود التطبيق ومشغلات PostgreSQL لا تثبت مقاومة العبث من مسؤول قاعدة بيانات كامل الصلاحيات يستطيع تعطيل المشغلات أو تعديل المخطط.
6. لم تُستخدم بيانات مالية حقيقية، ويجب مراجعة سياسة التشغيل والصلاحيات والاحتفاظ والتدقيق قبل النشر الإنتاجي.
