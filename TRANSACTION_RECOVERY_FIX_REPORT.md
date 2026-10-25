# تقرير تنفيذ: إصلاح تكافؤ طلبات استعادة العملية

**المشروع:** Enterprise Finance Platform
**التاريخ:** 2026-10-24
**النطاق:** إصلاح اختلاف تحقق Recovery بين Java وPostgreSQL فقط

## 1. سبب العيب والأدلة

تم فحص التنفيذ قبل التعديل في:

- `src/main/java/com/example/platform/transactionengine/application/FinancialOperationService.java`
- `src/main/resources/db/migration/V17__create_transaction_engine.sql`
- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`

في Java، الدالة `sameRequest` تقارن الحقول التالية:

- `referenceType` باستخدام `Objects.equals`، لذلك تتعامل مع `NULL` كقيمة متكافئة عندما تكون في السجلين.
- `referenceId` باستخدام `Objects.equals`.
- `requiresAvailableFunds` بالمساواة المنطقية.

كما أن `normalize` يفرض قاعدة أن `referenceType` و`referenceId` كلاهما `NULL` أو كلاهما غير `NULL`، ويطبع المبلغ وفق سياسة العملة قبل المقارنة. وتستخدم Java مقارنة رقمية للمبلغ (`compareTo`) وتتحقق من تطابق بقية حقول الطلب.

أما شرط الاستعادة في Trigger الموجود في V17 فكان يقارن:

- الحالة `FAILED`
- نوع العملية
- نوع ومصدر الطلب ومعرف المصدر
- الحساب
- المبلغ
- العملة
- بصمة الطلب

لكنه لم يقارن `reference_type` أو `reference_id` أو `requires_available_funds`. لذلك كان من الممكن نظريًا تمرير إدراج مباشر في PostgreSQL لعملية Recovery تختلف في أحد هذه الحقول، رغم أن Java ترفض الطلب نفسه.

استخدم V18 مقارنة `IS NOT DISTINCT FROM` للحقول المرجعية القابلة لـ`NULL`، وهي مطابقة لدلالة `Objects.equals` في Java، مع مقارنة مباشرة للعلامة المنطقية `requires_available_funds`.

## 2. الملفات التي تغيرت

1. `src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql`
2. `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`
3. `TRANSACTION_RECOVERY_FIX_REPORT.md` — هذا التقرير

لم يتم تعديل V17 أو أي ترحيل سابق، ولم يتم تعديل Java أو أي وحدة مالية أخرى.

## 3. تفاصيل V18

أضاف V18:

- الدالة `transaction_engine_recovery_request_equivalence_guard()`.
- Trigger باسم `transaction_engine_recovery_request_equivalence_guard_trigger` يعمل قبل إدراج عملية جديدة.
- عند وجود `recovery_of_operation_id`، يتطلب Trigger أن يكون السجل الأب بحالة `FAILED` وأن تتطابق جميع حقول تكافؤ الطلب:
  - `operation_type`
  - `source_type`
  - `source_id`
  - `reference_type`
  - `reference_id`
  - `customer_account_id`
  - `amount`
  - `currency_code`
  - `requires_available_funds`
  - `request_fingerprint`

لا يغير V18 السجلات الموجودة، ولا يعدل Trigger V17، ولا يضيف تحويلات أو مدفوعات أو API جديدة.

## 4. الاختبارات المنفذة والنتائج

### الاختبارات المركزة

الأمر الفعلي بعد تجهيز JDK 21 وقاعدة الاختبار المعزولة:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=FinancialOperationEngineIntegrationTests test
```

النتيجة:

- **11 اختبارًا**
- **0 إخفاقات**
- **0 أخطاء**
- **0 اختبارات متخطاة**
- `BUILD SUCCESS`

تتضمن الاختبارات الجديدة رفض PostgreSQL للاستعادة عند تغيير كل حقل منفردًا:

- `reference_type`
- `reference_id`
- `requires_available_funds`

كما تغطي الاختبارات الموجودة نجاح Recovery المطابق، والتراجع عند فشل العمل المحلي، وعدم فساد العملية الأصلية، والحجز والقيد، والتنفيذ المتزامن.

### التحقق الكامل

الأمر الفعلي:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B clean verify
```

النتيجة النهائية من تقارير Surefire:

- **143 اختبارًا**
- **0 إخفاقات**
- **0 أخطاء**
- **0 اختبارات متخطاة**
- **27 مجموعة Surefire**
- `BUILD SUCCESS`

قاعدة الاختبار المستخدمة كانت PostgreSQL 16.15 على `localhost:5433/platform_test`. طبّق Flyway الإصدارات V1 إلى V18 بنجاح، وسجلت قاعدة الاختبار:

```text
18 | V18__guard_transaction_recovery_request_equivalence.sql | success=true
```

### فحوص Git

الأمر:

```bash
git diff --check
git status --short --branch
git diff --stat
git diff
```

النتيجة:

- `git diff --check`: ناجح.
- Git أظهر فقط ملف اختبار معدل وملف V18 جديدًا، إضافة إلى هذا التقرير.
- لا توجد تغييرات staged أو ملفات غير مرتبطة بالإصلاح.
- لم تُستخدم أوامر Git تدميرية.

## 5. المخاطر المتبقية

- قاعدة البيانات تحتوي على Trigger V17 القديم وTrigger V18 الجديد؛ هذا مقصود للحفاظ على التوافق وعدم تعديل ترحيل مطبق سابقًا.
- Java ما زال هو بوابة التحقق الأولى، بينما V18 يضيف الحماية المكافئة على مستوى قاعدة البيانات ضد الإدراجات المباشرة أو مسارات مستقبلية تتجاوز Java.
- قاعدة `reference_type`/`reference_id` المتبادلة `NULL` ما زالت تُفرض في Java عبر `normalize`. V18 يقارن القيم كما هي باستخدام `IS NOT DISTINCT FROM` ولا يخترع تغييرًا لبيانات تاريخية.
- الإصلاح لا يضيف تكاملات خارجية، ولا يثبت جاهزية عمليات التحويل أو الدفع، ولا يغير حدود محرك العمليات المحلي.
- الاختبارات هي اختبارات تكامل على PostgreSQL محلية معزولة وليست اختبار حمل أو اختبار إنتاج.

## 6. القرار

**الإصلاح مقبول ضمن نطاق المهمة.**

تم إثبات العيب قبل التعديل، وإضافة V18 دون تعديل V17، وإضافة اختبارات سلبية لكل حقل من الحقول الثلاثة، والتحقق من Recovery المطابق، والتراجع، والتزامن، وسلامة العملية الأصلية، ثم اجتياز مجموعة التحقق الكاملة دون إخفاقات.

لا توجد حاجة إلى عمل إضافي ضمن هذه المهمة. لا ينبغي الانتقال إلى بناء تحويلات أو مدفوعات بناءً على هذا الإصلاح وحده.
