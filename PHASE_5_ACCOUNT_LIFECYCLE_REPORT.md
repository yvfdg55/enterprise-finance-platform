# تقرير المرحلة الخامسة: توسعة دورة حياة الحساب

## الحالات الجديدة

أضيفت حالتا:

- `DORMANT`: حساب خامل، لا يسمح له بإنشاء عمليات مالية أو حجوزات جديدة، ويمكن إعادته إلى `ACTIVE` بعد موافقة workflow.
- `BLOCKED`: حساب محظور، لا يسمح له بالعمليات أو الحجوزات أو الترحيل، ولا يمكن رفع الحظر إلا بموافقة workflow منفصلة.

الحالات السابقة بقيت كما هي:

```text
PENDING_ACTIVATION -> ACTIVE -> FROZEN -> ACTIVE
                                      \-> CLOSED
```

والانتقالات الجديدة:

```text
ACTIVE -> DORMANT -> ACTIVE
ACTIVE/FROZEN/DORMANT -> BLOCKED -> ACTIVE
PENDING_ACTIVATION/ACTIVE/FROZEN/DORMANT/BLOCKED -> CLOSED
```

الإغلاق لا يزال مشروطًا بعدم وجود حجوزات نشطة، وعدم وجود قيود معلقة، وصفر رصيد.

## قاعدة البيانات والـworkflow

أضيف ترحيل `V33__expand_customer_account_lifecycle.sql` ليقوم بـ:

- توسيع قيد حالات الحساب.
- توسيع قيد أنواع إجراءات workflow.
- إضافة صلاحيات:
  - `accounts:dormant`
  - `accounts:block`
  - `accounts:unblock`
- إضافة سياسات workflow:
  - `ACCOUNT_DORMANT`
  - `ACCOUNT_BLOCK`
  - `ACCOUNT_UNBLOCK`
- تحديث حارس انتقالات الحساب.
- تحديث حارس إدراج إجراء workflow لربط كل إجراء بطلبه المعتمد الصحيح.

تظل كل الانتقالات محمية بقفل الحساب، وبطلب workflow معتمد، وبسجل إجراء append-only، كما يستمر حارس قاعدة البيانات في منع تحديث الحالة مباشرة دون الإجراء المصرح.

## API

أضيفت المسارات:

```text
POST /api/accounts/{accountId}/dormant
POST /api/accounts/{accountId}/block
POST /api/accounts/{accountId}/unblock
```

وتستخدم نفس جسم الطلب الحالي الذي يحتوي على `approvedWorkflowRequestId` و`reasonCode`.

## قواعد التشغيل

الطبقات الحالية التي تسمح بالعمليات المالية، حجوزات الرصيد، أو ربط حركة دفتر الأستاذ تشترط `ACTIVE` صراحة؛ لذلك لا تدخل الحسابات `DORMANT` أو `BLOCKED` إلى النشاط المالي. كما أن `FROZEN` بقي غير نشط ماليًا.

إعادة التفعيل من `FROZEN` أو `DORMANT` تستخدم صلاحية `accounts:reactivate` وطلب `ACCOUNT_REACTIVATE`، بينما رفع الحظر له مسار مستقل وصلاحية وطلب مستقلان.

## التحقق

- `git diff --check`: نجح.
- `./mvnw -B -DskipTests package`: نجح، بما في ذلك تجميع الاختبارات.
- لم يتم تشغيل اختبار PostgreSQL فعليًا بعد لأن قاعدة الاختبار على `localhost:5433` غير متاحة في البيئة. يلزم تشغيل اختبارات migration والانتقالات عند توفر PostgreSQL للتأكد من أسماء القيود، trigger order، والموافقة الفعلية لكل انتقال.
