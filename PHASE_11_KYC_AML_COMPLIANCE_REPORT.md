# تقرير المرحلة الحادية عشرة: KYC وAML والرقابة

## ما تم تنفيذه

تمت إضافة طبقة امتثال صريحة فوق وحدة KYC الحالية، دون اختلاق قواعد تنظيمية أو تحويل الإشارات إلى قرارات امتثال آلية غير موثقة.

### 1. تصنيف المخاطر

أضيف جدول `compliance_risk_assessments` لتسجيل تقييمات مخاطر العملاء بالمستويات:

- `UNASSESSED`
- `LOW`
- `MEDIUM`
- `HIGH`

التقييم يبدأ في حالة `PROPOSED` ولا يصبح `APPROVED` إلا بقرار مستقل. يمنع النظام اعتماد المقترح من نفس المستخدم الذي أنشأه. يحتفظ النموذج بسبب مرمّز وقرار مرمّز دون تخزين ملاحظات حرة قد تحتوي بيانات حساسة.

عند اعتماد تقييم جديد، يُوسم التقييم المعتمد السابق لنفس العميل `SUPERSEDED` بدل تعديله أو حذفه، مع الحفاظ على التاريخ.

### 2. حالات المراجعة

أضيف `compliance_review_cases` بأنواع:

- `KYC_REFRESH`
- `AML_ALERT`
- `MANUAL_REVIEW`

وتنتقل الحالات من `OPEN` أو `UNDER_REVIEW` إلى `RESOLVED` أو `REJECTED` بقرار مرمّز. القرار لا يفسر نفسه كقرار تنظيمي عام؛ فهو سجل قرار داخلي يحتاج إلى سياسة المؤسسة واعتماد مسؤول الامتثال.

### 3. القيود والـ hold

أضيف `compliance_restrictions` بالأنواع:

- `ACCOUNT_OPENING`
- `OUTBOUND_TRANSFER`
- `FULL_SERVICE`

كل قيد مرتبط بسبب وفاعل ووقت، ويمكن تحريره فقط بقرار منفصل مع سبب تحرير. قيد `ACCOUNT_OPENING` أو `FULL_SERVICE` يمنع تفعيل حساب العميل بعد فحص KYC، دون حذف الحساب أو بيانات KYC.

تم الاحتفاظ بـ Legal Holds الموجودة في وحدة الخصوصية كآلية مستقلة؛ فهي لا تُخلط مع القيود الامتثالية.

### 4. سجل القرارات

أضيف `compliance_decision_audit`، كما تُسجل الأحداث في سجل التدقيق المركزي، بما في ذلك:

- اقتراح تقييم المخاطر.
- اعتماد أو رفض التقييم.
- فتح حالة مراجعة.
- حسم حالة المراجعة.
- وضع القيد.
- تحرير القيد.

لا يسجل النظام محتوى مستندات KYC أو الحقول المستخرجة ضمن هذا السجل.

## الواجهات

```text
POST /api/compliance/risk-assessments
POST /api/compliance/risk-assessments/{id}/decision
GET  /api/compliance/risk-assessments/{id}

POST /api/compliance/review-cases
POST /api/compliance/review-cases/{id}/decision
GET  /api/compliance/review-cases/{id}

POST /api/compliance/restrictions
POST /api/compliance/restrictions/{id}/release
GET  /api/compliance/restrictions/{id}
```

رموز القرارات مقيدة صراحة:

- تقييم المخاطر: `APPROVE` أو `DECLINE`.
- حالة المراجعة: `RESOLVE` أو `REJECT`.

## الصلاحيات

تمت إضافة صلاحيات مستقلة:

```text
compliance:risk:propose
compliance:risk:approve
compliance:review:manage
compliance:restriction:manage
compliance:read
```

لا تمنح الهجرة الصلاحيات تلقائيًا لأي دور.

## ما يحتاج اعتمادًا مصرفيًا أو قانونيًا

القيم المقبولة لمستويات المخاطر، أسباب AML، مدد الاحتفاظ، معايير المطابقة، تعريف التحويل الخارجي، حدود التصعيد، والآثار التشغيلية لكل مستوى خطر يجب أن تعتمدها المؤسسة ومسؤول الامتثال والمستشار القانوني قبل الإنتاج. التنفيذ الحالي يوفر سجلًا قابلًا للتدقيق ومسار موافقة، ولا يقرر أن عميلًا عالي المخاطر محظور قانونيًا من تلقاء نفسه.

## التحقق

نجح `./mvnw -B -DskipTests package` بعد تصحيح اسم حقل الطلب، ونجح `git diff --check`. لم تُشغّل اختبارات PostgreSQL التكاملية لأن قاعدة الاختبار على `localhost:5433` غير متاحة في البيئة الحالية.
