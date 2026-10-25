# تقرير COMMIT الملتبس والتعافي الآمن لمحرك العمليات

**المشروع:** Enterprise Finance Platform
**التاريخ:** 2026-10-25
**القرار:** **B — لا توجد فجوة production مثبتة؛ أضيفت اختبارات إثبات فقط**

## 1. Baseline والحفاظ على المستودع

- المستودع: `/home/ubuntu/enterprise-finance-platform`
- الجذر الفعلي مطابق للمسار أعلاه.
- الفرع: `main`
- HEAD الحالي أثناء بدء المهمة: `755ce3221b252b73dc6f2f06ae03a346bb83d90b`
- قاعدة الاختبار: `jdbc:postgresql://localhost:5433/platform_test`
- PostgreSQL الاختبارية كانت جاهزة وتقبل الاتصالات على المنفذ 5433.
- Profile المستخدم: `test`.
- Flyway فعّال، والمخطط الاختباري كان عند الإصدار 18 ومحدثاً.
- لا توجد ملفات staged في baseline.
- كانت هناك تغييرات unstaged وuntracked سابقة؛ تم الحفاظ عليها جميعاً ولم تُستبدل أو تُحذف.
- لم يُنفذ `git reset --hard` أو `git clean` أو `mvn clean` أو `git checkout` أو `git fetch` أو `git pull` أو commit أو push أو deploy.

## 2. المسار الفعلي للعملية

### الإنشاء والهوية

`FinancialOperationService.initiate` يطبع الأمر، يحسب hash لمفتاح idempotency وhash للطلب، ثم ينشئ السجل في معاملة `REQUIRES_NEW`. يستخدم المستودع:

```sql
ON CONFLICT (idempotency_key_hash) DO NOTHING
```

وعند التعارض يعيد السجل السابق إذا كان payload مطابقاً، ويرفض payload المختلف.

### التنفيذ والمعاملة

`execute` يفتح معاملة `REQUIRES_NEW`. داخل المعاملة نفسها يحدث ما يلي:

1. قراءة سجل العملية مع `FOR UPDATE`.
2. رفض الحالات النهائية `COMPLETED`, `FAILED`, `REVERSED` وإعادة النتيجة المحفوظة بدلاً من إعادة العمل.
3. نقل `INITIATED` إلى `PROCESSING`.
4. قفل الحساب والتحقق من الحالة والعملة والدقة والرصيد المتاح.
5. تنفيذ worker المحلي.
6. التحقق من القيد والحجز والروابط عبر `validateResult`.
7. نقل العملية إلى `COMPLETED`.
8. تسجيل أحداث التنفيذ.
9. commit واحد للآثار المحلية.

فشل `RuntimeException` داخل العمل يؤدي إلى rollback للمعاملة المحلية، ثم تسجل معاملة منفصلة حالة `FAILED` برمز ثابت منقح. أما فشل العامل المفاجئ قبل commit، كما في الاختبار السابق، فيؤدي إلى rollback وتبقى العملية `INITIATED`.

### Recovery

Recovery ليس إعادة تنفيذ لنفس السجل الفاشل؛ بل ينشئ عملية جديدة مرتبطة بـ`recovery_of_operation_id`، بمفتاح idempotency جديد، مع تحقق من تطابق الطلب. قاعدة البيانات تمنع أكثر من recovery واحد للعملية الأصلية عبر unique index.

## 3. تحليل COMMIT الملتبس

### ما يمكن إثباته من الكود الحالي

داخل حدود PostgreSQL والمعاملة المحلية:

- لا توجد نافذة بين اعتماد `PROCESSING` أو القيد أو الحجز وبين commit مستقل؛ هذه الآثار ضمن معاملة واحدة.
- إذا لم يحدث commit، يجب ألا تبقى آثار مالية جزئية.
- إذا أصبحت العملية `COMPLETED` في قراءة لاحقة، فالحالة المحفوظة هي مصدر الحقيقة، وليس ذاكرة العامل.
- إعادة استدعاء `execute` لعملية نهائية لا تستدعي worker مرة أخرى.
- إعادة إرسال نفس طلب idempotency يعيد السجل السابق ولا ينشئ عملية ثانية.
- وجود قيد ledger أو capture لا يُستخدم وحده لإعلان نجاح؛ `markCompleted` و`validateResult` وحالة العملية المحفوظة مطلوبة.

### ما لا يمكن إثباته بأدوات الاختبار الحالية

لا يوجد في المشروع حالياً proxy أو fault-injection على مستوى PostgreSQL/JDBC يضمن التسلسل التالي بدقة:

1. PostgreSQL ينفذ commit بنجاح.
2. ينقطع الاتصال بعد commit وقبل وصول ACK إلى العامل.
3. العامل يرى استثناء اتصال حقيقياً.

لا يصح اعتبار `AssertionError` وحده دليلاً على فقد ACK بعد commit؛ الاختبار السابق يثبت rollback قبل commit فقط. لذلك لم يتم اختراع تعديل production أو recovery جديد للتعامل مع حالة غير قابلة للإعادة حالياً.

كذلك لم يتم إيقاف قاعدة الاختبار أو قتل backend أثناء الاختبارات، لتجنب إفساد قاعدة مشتركة أو تحويل اختبار محلي إلى اختبار غير حتمي.

## 4. التغيير المنفذ

تم تعديل ملف اختبار واحد:

`src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`

أضيف الاختبار:

`persistedCompletionIsAuthoritativeWhenTheClientRetriesTheSameRequest`

ويثبت أن:

1. العملية تنفذ وتُحفظ `COMPLETED` مع قيد وحجز.
2. تجاهل القيمة المرجعة من استدعاء التنفيذ لا يغيّر الحقيقة المحفوظة.
3. إعادة قراءة العملية من قاعدة البيانات تعيد `COMPLETED`.
4. إعادة إرسال نفس الأمر بنفس مفتاح idempotency يعيد نفس `operation_id`.
5. لا يوجد أكثر من قيد GL واحد ولا أكثر من reservation ملتقط واحد.
6. لا يُخصم الرصيد مرة ثانية.

تم الحفاظ على الاختبار السابق:

`abruptWorkerFailureRollsBackAndAllowsDeterministicRetry`

ولم يُضعف أو يُحذف.

لم تُعدّل production source، ولم تُضف migration، ولم تتغير قواعد المحاسبة أو API أو صلاحيات recovery.

## 5. الاختبارات الفعلية

### الاختبارات المركزة

الأمر:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD='platform_test'
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=FinancialOperationEngineIntegrationTests test
```

النتيجة:

```text
Tests run: 16
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

### مجموعة التحقق الكاملة

الأمر:

```bash
./mvnw -B verify
```

النتيجة:

```text
Tests run: 169
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

ظهرت أثناء بعض اختبارات dev/workflow رسائل scheduler عن اتصال مقصود إلى `127.0.0.1:1`، لكنها لم تنتج failures أو errors في Surefire ولم تؤثر على نجاح البناء. قاعدة الاختبار المالية المستخدمة بقيت `localhost:5433/platform_test`.

### مراجعة whitespace وGit

تم تشغيل:

```bash
git diff --check
```

والنتيجة ناجحة. بقيت التغييرات السابقة كما هي، مع إضافة اختبار هذا milestone وهذا التقرير فقط.

## 6. مصفوفة التغطية والحدود

| السيناريو | النتيجة | الدليل |
|---|---|---|
| A — commit ناجح ثم إعادة قراءة الحالة | **PARTIAL / مثبت منطقياً لا شبكياً** | اختبار replay يثبت أن الحالة المحفوظة تمنع التكرار، لكنه لا يقطع ACK الحقيقي بعد commit |
| B — rollback قبل commit | **VERIFIED** | `abruptWorkerFailureRollsBackAndAllowsDeterministicRetry` |
| C — إعادة الطلب بنفس idempotency | **VERIFIED** | اختبارات idempotency الحالية والجديد بعد completion |
| D — recovery متزامن | **VERIFIED ضمن الحالات الحالية** | اختبارات المحرك السابقة الخاصة بالتنافس وقيود recovery |
| E — فشل قاعدة البيانات أثناء التحقق | **UNVERIFIED** | لم تُستخدم محاكاة اتصال غير حتمية أو قاعدة مشتركة، ولا توجد آلية fault-injection معزولة حالياً |

## 7. القرار

لا توجد فجوة production مثبتة تستلزم تعديل `FinancialOperationService` أو `FinancialOperationRepository` أو المخطط. الآلية الحالية تعتمد على الحالة المحفوظة، القفل، idempotency، والقيود الموجودة بما يكفي للحالات المحلية التي أمكن تشغيلها بأمان.

إضافة recovery جديد أو حالة `UNKNOWN` أو outbox أو distributed transaction ستكون توسعة غير مبررة في هذه المرحلة، وقد تخلق سياسة إعادة محاولة لم يعتمدها المشروع.

**قرار milestone:** مقبول كإثبات آمن محدود النطاق، وليس إثباتاً كاملاً لفقد ACK بعد commit.

## 8. المخاطر المتبقية والخطوة التالية الوحيدة

الخطر المتبقي هو commit الملتبس الحقيقي الناتج عن انقطاع اتصال بعد commit وقبل ACK، إضافة إلى فشل قاعدة البيانات أثناء قراءة الحالة. لا يجوز إعلان النجاح أو الفشل من استثناء العامل وحده في مثل هذه الحالة.

الخطوة التالية الوحيدة الموصى بها: توفير أداة اختبار معزولة ومتحكم بها على مستوى JDBC/proxy أو PostgreSQL لاختبار فقد ACK الحقيقي، ثم إعادة تقييم الحاجة إلى أي تغيير production بناءً على نتيجة ذلك الاختبار. لا يُنصح بإضافة آلية recovery أو حالة جديدة قبل توفر هذا الدليل.
