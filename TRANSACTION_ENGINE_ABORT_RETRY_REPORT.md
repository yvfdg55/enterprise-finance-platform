# تقرير Milestone: التعافي الحتمي بعد فشل عامل التنفيذ

**المشروع:** Enterprise Finance Platform
**التاريخ:** 2026-10-24
**النطاق:** اختبار PostgreSQL معزول فقط
**قاعدة الاختبار:** `localhost:5433/platform_test`
**HEAD قبل التعديل:** `755ce3221b252b73dc6f2f06ae03a346bb83d90b`

## 1. سبب اختيار milestone

أغلقت الأعمال السابقة فجوات التنافس بين الخصومات، والتراجع بعد capture، وسباق recovery. بقيت فجوة دليل موثقة حول ما يحدث إذا توقف عامل التنفيذ بشكل مفاجئ بعد تنفيذ العمل المالي داخل المعاملة وقبل commit.

الكود الحالي يضع `PROCESSING` والـledger والreservation وأحداث التنفيذ داخل معاملة واحدة. إذا حدث `Error` غير ملتقط قبل commit، يجب أن تتراجع المعاملة كاملة، وتبقى العملية `INITIATED` بحيث يمكن إعادة تنفيذها. هذا الاختبار يثبت السلوك الفعلي دون اختراع recovery جديد أو تعديل قواعد محاسبية.

## 2. التغيير المنفذ

تم تعديل ملف اختبار واحد فقط:

- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`

أضيف الاختبار:

- `abruptWorkerFailureRollsBackAndAllowsDeterministicRetry`

الاختبار ينفذ المسار التالي:

1. إنشاء عملية `INITIATED` تتطلب أموالاً متاحة.
2. تنفيذ `reservation -> ledger posting -> capture` داخل worker.
3. رفع `AssertionError` يحاكي توقف العامل قبل commit.
4. إثبات أن العملية بقيت `INITIATED`.
5. إثبات عدم وجود قيد GL أو reservation مرتبط أو أثر جزئي.
6. إعادة تنفيذ العملية بالـworker الطبيعي.
7. إثبات نجاحها كعملية `COMPLETED` مع قيد وحجز مرتبطين.

لم تُعدّل ملفات production، ولم تُنشأ migration، ولم تُغيّر قواعد accounting أو API أو صلاحيات.

## 3. الخصائص المالية والأمنية المثبتة

- الذرية: آثار القيد والحجز لا تبقى بعد الفشل قبل commit.
- عدم وجود إنفاق مزدوج: لا توجد آثار مالية قبل retry الناجح.
- قابلية retry الحتمية: العملية لا تعلق في `PROCESSING` بعد rollback المعاملة.
- اتساق الروابط: retry الناجح ينشئ روابط ledger/reservation المعتادة عبر المسار الموجود.
- عدم تسريب نص الخطأ أو بياناته: الاختبار يمر عبر آلية الفشل الحالية ولا يضيف persistence لرسالة الاستثناء.
- العزل: PostgreSQL الاختبارية المحلية فقط، دون إنتاج أو خدمات مالية خارجية.

## 4. الاختبارات الفعلية

### الاختبار المركز

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD='platform_test'
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=FinancialOperationEngineIntegrationTests test
```

النتيجة الفعلية:

```text
Tests run: 15
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

### التحقق الكامل

```bash
./mvnw -B verify
```

النتيجة الفعلية:

```text
Tests run: 168
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

ظهرت رسائل اتصال مرفوض إلى `127.0.0.1:1` من scheduler/dev-profile المقصود في الاختبارات؛ لم تتحول إلى failure أو error نهائي، وظلت قاعدة الاختبار المالية على `localhost:5433/platform_test`.

لم يُستخدم `mvn clean`، ولم تُستخدم أوامر Git مدمرة، ولم تُجرَ migrations يدوياً.

## 5. حالة Git والمراجعة

تم الحفاظ على كل التغييرات السابقة staged/unstaged/untracked. التغيير الجديد ضمن هذه المهمة هو اختبار المحرك وهذا التقرير فقط.

تم تشغيل:

```bash
git diff --check
```

والنتيجة ناجحة دون أخطاء whitespace.

## 6. حدود الدليل

هذا الاختبار يحاكي فشلاً مفاجئاً قبل commit داخل حدود JVM/المعاملة باستخدام `AssertionError`. لا يثبت سلوك انقطاع الطاقة أو فقدان الشبكة بعد أن يؤكد PostgreSQL commit، ولا يثبت حدود الأنظمة الخارجية أو outbox، إذ لا توجد تكاملات خارجية في المشروع.

كما أنه لا يضيف إعادة محاولة تلقائية؛ retry ما زال قرار المستدعي عبر استدعاء التنفيذ للعملية `INITIATED`.

## 7. القرار والخطوة التالية

الـmilestone مقبول كإثبات تكاملي للتراجع وإعادة المحاولة بعد فشل عامل التنفيذ. لا يثبت ذلك الجاهزية الإنتاجية أو الاعتماد القانوني أو صلاحية التحويلات المحلية.

الخطوة التالية الوحيدة الموصى بها: تصميم واعتماد سياسة تشغيلية منفصلة لسلوك commit الملتبس وانقطاع العملية/قاعدة البيانات، قبل إضافة أي تكامل خارجي أو منتج تحويلات.
