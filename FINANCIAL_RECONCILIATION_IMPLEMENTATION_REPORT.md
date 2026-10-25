# تقرير تنفيذ محرك المطابقة المالية

## 1. النطاق والقرار

تم تنفيذ محرك قراءة داخلي للمطابقة المالية وفق Rule Set v1 المعتمد في `FINANCIAL_RECONCILIATION_RULESET_V1_APPROVAL.md`. المحرك لا ينفذ تحويلات أو مدفوعات، ولا يكتب إلى جداول الأعمال المالية، ولا يضيف واجهة API أو صلاحيات جديدة.

القرار: **مقبول كتنفيذ قراءة أولي قابل للمراجعة، وليس اعتماداً للإنتاج أو تفويضاً للتحويلات المحلية**. يلزم تنفيذ خطوة تحقق إضافية قبل اعتبار كل قاعدة مثبتة تجريبياً: إنشاء fixtures PostgreSQL معزولة تنتج تناقضاً واحداً لكل قاعدة من القواعد الستة عشر ثم إثبات اكتشافه.

## 2. التغييرات المنفذة

أضيفت الملفات التالية:

- `src/main/java/com/example/platform/reconciliation/persistence/ReconciliationReadRepository.java`: استعلامات JDBC للقراءة فقط لقواعد GL ودفتر الحسابات الفرعي والحجوزات ومحرك العمليات، مع إرجاع نوع السجل ومعرفه ودليل مختصر.
- `src/main/java/com/example/platform/reconciliation/application/FinancialReconciliationService.java`: orchestration موحد داخل معاملة واحدة، توليد `reconciliationRunId`، ربط الرسائل العربية/الإنجليزية، وتحديد القواعد المحجوبة.
- `src/main/java/com/example/platform/reconciliation/domain/ReconciliationFinding.java`: نموذج finding قابل للتتبع إلى run وقاعدة وسجل.
- `src/main/java/com/example/platform/reconciliation/domain/ReconciliationReport.java`: نموذج التقرير وبيانات snapshot وعدادات القواعد والاستعلامات.
- `src/test/java/com/example/platform/FinancialReconciliationIntegrationTests.java`: اختبارا PostgreSQL للتشغيل داخل snapshot ثابت القراءة وت resolve للرسائل العربية.
- أضيفت مفاتيح الرسائل الخاصة بأوصاف findings إلى `messages_en.properties` و`messages_ar.properties` دون تغيير رموز الأخطاء أو قيم قاعدة البيانات.

لم تُنشأ migration جديدة ولم تُعدّل migrations V1–V18. التغييرات الموجودة مسبقاً في المستودع، بما فيها V18 وتقارير المهام السابقة، حُفظت كما هي.

## 3. عقد القراءة والعزل

الخدمة تستخدم:

```text
@Transactional(propagation = REQUIRES_NEW,
               isolation = REPEATABLE_READ,
               readOnly = true)
```

وقبل أول استعلام قاعدة:

- `SET LOCAL statement_timeout = '30s'`
- `SET LOCAL lock_timeout = '2s'`
- قراءة `current_setting('transaction_isolation')` و`current_setting('transaction_read_only')`.

إذا لم تكن القيم الفعلية `repeatable read` و`on` تتوقف الخدمة باستثناء بدلاً من متابعة المطابقة. كل الاستعلامات تنفذ عبر `JdbcTemplate` المرتبط بالمعاملة نفسها. لا تستدعي الخدمة audit writer، لأن الكتابة إلى audit في معاملة أخرى ستخرق عقد المصدر read-only؛ لذلك يعاد `reconciliationRunId` للتتبع الداخلي دون إنشاء أثر كتابة جديد.

## 4. القواعد المنفذة

| Rule ID | قاعدة التحقق | التصنيف |
|---|---|---|
| GL-001 | توازن القيد المنشور أو المعكوس وعدم وجود قيد بأقل من سطرين | DEFINITIVE |
| GL-002 | تطابق عملة السطر ودقته مع سياسة العملة | DEFINITIVE |
| GL-004 | رابط العكس، تساوي عدد السطور، وانعكاس side/amount/account | DEFINITIVE |
| SUBLEDGER-001 | عدم وجود حركة فرعية بلا قيد مصدر منشور صالح | DEFINITIVE |
| SUBLEDGER-002 | تطابق الحساب والعملة والمصدر مع mapping حساب العميل | DEFINITIVE |
| SUBLEDGER-003 | تطابق side وamount وسطر control-account الوحيد | DEFINITIVE |
| SUBLEDGER-004 | تطابق رابط عكس الحركة الفرعية مع القيد العكسي | DEFINITIVE |
| SUBLEDGER-005 | اكتشاف الحركة المفقودة أو المكررة | DEFINITIVE |
| RESERVATION-001 | صحة حالات الحجز والطوابع الزمنية والحقول النهائية | DEFINITIVE |
| RESERVATION-002 | تطابق capture مع قيد GL المدين الوحيد وحركة الدفتر الفرعي | DEFINITIVE |
| RESERVATION-003 | عدم مطالبة حجوزات متعددة بقيد capture واحد | DEFINITIVE |
| OPERATION-001 | اتساق حقول حالة العملية ومراجع الأثر | DEFINITIVE |
| OPERATION-002 | تطابق العملية المكتملة مع GL/subledger/reservation | DEFINITIVE |
| OPERATION-003 | عدم وجود أثر مالي مباشر لعملية FAILED | DEFINITIVE |
| OPERATION-004 | تكافؤ recovery مع العملية الفاشلة، بما فيه reference وfunds flag | DEFINITIVE |
| OPERATION-005 | تطابق العملية REVERSED مع قيد العكس | DEFINITIVE |

يوجد 16 `ruleId` مميزاً و17 استعلاماً؛ السبب أن `SUBLEDGER-005` يخرج رمزين مستقلين (`SUBLEDGER_MISSING_MOVEMENT` و`SUBLEDGER_DUPLICATE_MOVEMENT`) مع بقاء القاعدة واحدة.

القواعد المحجوبة، كما نص عليها Rule Set، لا تُنفذ وتظهر في التقرير: `GL-003`, `GL-005`, `SUBLEDGER-006`, `RESERVATION-004`, `RESERVATION-005`, `OPERATION-006`.

## 5. الاختبارات والأوامر الفعلية

### الترجمة

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
./mvnw -B -DskipTests compile
```

النتيجة الفعلية: `BUILD SUCCESS`، مع ترجمة 235 ملف Java. ظهرت تحذيرات deprecated موجودة مسبقاً في MFA ولم تمنع البناء.

### الاختبار المركز

```bash
export TEST_DATABASE_PASSWORD='platform_test'
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=FinancialReconciliationIntegrationTests test
```

النتيجة النهائية الفعلية: `Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`، و`BUILD SUCCESS`.

- اتصل الاختبار بقاعدة PostgreSQL المعزولة `localhost:5433/platform_test`.
- تحقّق Flyway من 18 migration، وكانت قاعدة الاختبار عند الإصدار 18.
- أثبت الاختبار قيم `repeatable read` و`read-only` الفعلية.
- أثبت الاختبار تشغيل 16 قاعدة مميزة و17 استعلاماً، مع resolve للرسائل العربية الإقليمية.

حدثت محاولة أولى فاشلة بسبب كلمة مرور مستخدم قاعدة الاختبار، ثم عولجت محلياً في قاعدة الاختبار فقط، كما اكتشف الاختبار خطأ PostgreSQL حقيقياً في استعلام `SUBLEDGER-003` وتم إصلاحه قبل إعادة التشغيل. لا توجد محاولة اتصال بقاعدة إنتاج.

### مجموعة التحقق الكاملة

```bash
./mvnw -B verify
```

النتيجة الفعلية: `BUILD SUCCESS`، وعدادات Surefire:

```text
Tests:   152
Failures: 0
Errors:   0
Skipped:  0
```

### فحص diff

```bash
git diff --check
```

النتيجة الفعلية: نجاح دون مخرجات خطأ.

## 6. التغطية وحدود الدليل

المثبت فعلياً في هذه المهمة هو سلامة الترجمة، تحميل Spring، اتصال PostgreSQL المعزول، تنفيذ كل استعلامات القواعد في معاملة read-only/repeatable-read، وتكامل الترجمة الثنائية.

لم تُنفذ بعد fixtures عدائية مستقلة تنتج تناقضاً مصطنعاً لكل قاعدة من القواعد الستة عشر. لذلك لا يُسمح باستنتاج أن كل قاعدة اكتشفت حالة فساد فعلية من مجرد نجاح البناء أو خلو قاعدة الاختبار. كما أن findings لا تقوم بتصحيح السجلات ولا تنفذ audit write ولا تفرض علاجاً آلياً.

## 7. المخاطر المتبقية

- بعض القواعد تعتمد على دلالات accounting التي يجب أن يراجعها مختص محاسبي قبل اعتمادها النهائي.
- عدم وجود fixtures تناقضية لكل قاعدة يترك فجوة إثبات في detection path، رغم أن استعلامات القراءة نفسها مرت في الاختبار المركز.
- `manual_investigation_required` يعتمد على تصنيف القاعدة؛ لا يعني ذلك أن finding تم اعتماده أو علاجه.
- لا توجد واجهة استدعاء خارجية في هذه المهمة؛ لا ينبغي تعريض الخدمة عبر HTTP قبل تحديد سياسة الوصول والتدقيق المعتمدة.

## 8. الخطوة التالية الوحيدة الموصى بها

إنشاء مجموعة fixtures PostgreSQL معزولة تغطي كل قاعدة من القواعد الستة عشر بحالة تناقض واحدة، مع اختبار أن finding يحدد `ruleId` و`discrepancyCode` و`recordId` و`evidence` الصحيحين، ثم إعادة تشغيل `verify`.
