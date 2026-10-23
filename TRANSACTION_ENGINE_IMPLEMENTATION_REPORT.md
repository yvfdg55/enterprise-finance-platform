# تقرير تنفيذ وحدة transaction-engine

**التاريخ:** 23 أكتوبر 2026
**النطاق:** محرك داخلي لتنسيق العمليات المالية المحلية؛ لا تحويلات أو مدفوعات أو تكاملات خارجية.

## النتيجة

أُنشئت وحدة `com.example.platform.transactionengine` وأُضيف ترحيل Flyway جديد `V17__create_transaction_engine.sql`. بقيت ملفات الترحيلات السابقة دون تعديل في هذا العمل. رُبط المحرك بوحدات `accounts` و`balance` و`ledger` و`audit`، وأضيف اختبار PostgreSQL فعلي يثبت التكرار والتزامن والتراجع والعكس. لا يوجد Controller أو endpoint عام ولا معالج عملية مالي إنتاجي في هذه المرحلة.

## ما تم تنفيذه

- سجل موحد للعملية يشمل المعرف والنوع والحالة والمصدر والمرجع الاختياري والحساب والمبلغ والعملة وبصمة الطلب وروابط القيد والحجز والاسترداد. لا يخزن مفتاح idempotency الخام؛ يخزن SHA-256 له وللطلب.
- حالات `INITIATED`, `PROCESSING`, `COMPLETED`, `FAILED`, `REVERSED` وانتقالاتها مقيدة في PostgreSQL بمشغلات وفحوص، مع منع تعديل حقول الطلب وحذف السجلات أو `TRUNCATE` عبر التطبيق/المخطط.
- إعادة إرسال مفتاح ومحتوى مطابقين تعيد سجل العملية السابق، بينما يعاد المفتاح بمحتوى مختلف كخطأ. التنفيذ يقفل سجل العملية، ويقرأ الحساب تحت قفل، ويتأكد من نشاطه وعملته ودقة مبلغ العملة والرصيد المتاح قبل استدعاء العمل.
- واجهة `FinancialOperationWork` تنفذ العمل المحلي فقط داخل معاملة `REQUIRES_NEW`. يجب على العمل المؤهل للحجز إنشاء حجز مرتبط بالعملية واستهلاكه مع قيد GL مطابق؛ تتحقق الخدمة وقاعدة البيانات من أن القيد مرحّل، ومصدره/حسابه/عملته/مبلغ سطر التحكم مطابق، وأن الحجز `CAPTURED` ومربوط بالقيد عند اشتراط الرصيد.
- عند فشل التنفيذ المحلي، تتراجع كتابة القيد والحجز وسجلات التدقيق المرتبطة بالتنفيذ، ثم تحفظ معاملة منفصلة حالة فشل برمز ثابت منقح. لا تحفظ نصوص الاستثناء أو SQL أو بيانات المستخدم. رفض الصلاحية يوقف التنفيذ دون تغيير حالة العملية.
- التعافي صريح بعملية جديدة مرتبطة بسجل فاشل وبمفتاح جديد؛ يرفض تعديل محتوى الطلب، وتسمح قاعدة البيانات بعملية تعافٍ واحدة لكل فشل.
- مستمع عكس دفتر الأستاذ يربط القيد العكسي ويحوّل العملية إلى `REVERSED` ويسجل audit قبل commit العكس نفسه، دون تعديل القيد الأصلي أو الحجز.
- أضيفت صلاحيات مستقلة ورسائل بالعربية والإنجليزية وتصنيف privacy `TRANSACTION_OPERATION` المحمي، بسياسة احتفاظ `UNCONFIGURED` بدلاً من اختراع مدة قانونية.
- وثّق `ARCHITECTURE.md` حد المعاملة، سياسة الحالات والتعافي، ربط القيود والحجوزات، وتكاملات الأنظمة الخارجية المستقبلية. حُدّث `README.md` لتضمين V17.

## الملفات الخاصة بهذا التنفيذ

- `src/main/resources/db/migration/V17__create_transaction_engine.sql`
- ملفات الوحدة تحت `src/main/java/com/example/platform/transactionengine/`:
  - `application/FinancialOperationCommand.java`
  - `application/FinancialOperationContext.java`
  - `application/FinancialOperationResult.java`
  - `application/FinancialOperationReversalListener.java`
  - `application/FinancialOperationService.java`
  - `application/FinancialOperationWork.java`
  - `domain/FinancialOperationException.java`
  - `domain/FinancialOperationRecord.java`
  - `domain/FinancialOperationStatus.java`
  - `persistence/FinancialOperationRepository.java`
- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`
- `src/main/java/com/example/platform/api/error/ApiExceptionHandler.java`
- `src/main/resources/messages_ar.properties` و`src/main/resources/messages_en.properties`
- `src/test/java/com/example/platform/IdentityAuthorizationTestSupport.java`
- `src/test/java/com/example/platform/PrivacyGovernanceIntegrationTests.java`
- `README.md` و`ARCHITECTURE.md`

تتضمن مساحة العمل أيضاً تغييرات غير محفوظة سابقة لوحدات `workflow`, `privacy`, `ledger`, `accounts`, `balance` واختباراتها؛ هذه موروثة من مراحل العمل السابقة وليست تغييرات جديدة من تنفيذ transaction-engine.

## الاختبارات الفعلية

شُغّلت الاختبارات على PostgreSQL في profile `test`، بما في ذلك تطبيق Flyway V17:

- `FinancialOperationEngineIntegrationTests`: **8 اختبارات، 0 فشل، 0 أخطاء**.
- الأمر النهائي: `SPRING_PROFILES_ACTIVE=test ./mvnw -B clean verify`
- النتيجة: **140 اختباراً، 0 فشل، 0 أخطاء، 0 متخطّى؛ `BUILD SUCCESS`**.
- `git diff --check`: ناجح.

غطت اختبارات المحرك: replay متطابقاً واختلاف payload للمفتاح نفسه؛ قيد GL وحجزاً واستهلاكاً متطابقاً؛ تراجع القيد والحجز عند خطأ handler؛ التعافي كعملية جديدة؛ منافسة تنفيذ متزامن واحدة؛ الرفض قبل التنفيذ عند عدم كفاية المتاح؛ عكس قيد وربطه بالحالة؛ وتفويض القراءة والتنفيذ، بما في ذلك عدم تغيير الحالة عند غياب صلاحية balance.

أثناء التطوير كشف التشغيل الأول أن `AuditEventService` يتطلب معاملة فعالة؛ عولج ذلك بإدخال سجل العملية وحدث audit داخل المعاملة نفسها، ثم أعيد تشغيل الاختبار المستهدف واجتاز. نتيجة `clean verify` النهائية بعد آخر تعديل هي النتيجة المذكورة أعلاه.

## الحدود والمخاطر المتبقية

1. **لا توجد عمليات مالية إنتاجية فعلية:** العقد داخلي ويقبل handler موثوقاً؛ اختبارات التكامل فقط استخدمت قيوداً اصطناعية. لم تُنشأ تحويلات أو مدفوعات أو واجهات REST.
2. **لا تشمل المعاملة الأنظمة الخارجية:** لا يوجد اتصال ببنك أو شبكة دفع ولا Outbox/Inbox. أي تكامل لاحق يحتاج تسليماً مستقلاً وidempotency خارجية موثقة.
3. **موافقات workflow الخاصة بكل نوع عملية ليست قاعدة عامة في المحرك:** يجب على handler مستقبلي فرض سياسة موافقة العملية ذات الصلة قبل التنفيذ؛ لم تنشأ عملية عالية المخاطر في هذه المهمة.
4. **الأرشفة والاحتفاظ:** تصنيف العملية محمي وسياسة الاحتفاظ غير مهيأة إلى أن تعتمدها الجهة المختصة؛ لم تُخترع مدة قانونية.
5. **حد قاعدة البيانات:** مشغلات append-only تمنع التعديل والحذف عبر التطبيق والصلاحيات العادية، لكنها ليست دليلاً على مقاومة مسؤول قاعدة بيانات يملك امتيازات كاملة.
6. قد يؤدي فشل اتصال عند commit إلى بقاء العملية `INITIATED` إذا تعذر تأكيد نتيجة المعاملة؛ لا تحفظ آثاراً جزئية وفق حدود PostgreSQL، ويعيد الاستدعاء بالمفتاح نفسه النتيجة الحالية أو يحاول التنفيذ مجدداً. لم تُضف إعادة محاولة تلقائية.

لم تبدأ هذه المهمة بناء التحويلات أو المدفوعات.
