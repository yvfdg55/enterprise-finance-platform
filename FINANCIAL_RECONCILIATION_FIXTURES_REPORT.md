# تقرير إثبات Fixtures لمحرك المطابقة المالية

**المشروع:** Enterprise Finance Platform
**النطاق:** إثبات الكشف لقواعد المطابقة المالية في PostgreSQL المعزولة
**التاريخ:** 2026-10-24
**قاعدة البيانات:** `localhost:5433/platform_test` فقط
**الإصدار المطبق:** Flyway V18

## 1. القرار التنفيذي

تمت إضافة اختبارات تكامل PostgreSQL إلى `FinancialReconciliationIntegrationTests.java`. الاختبارات تنشئ fixture سليماً، تثبت أن baseline لا ينتج finding على معرفات الـfixture، ثم تدخل تناقضاً واحداً وتثبت أن التقرير يعيد `ruleId` و`discrepancyCode` و`recordId` الصحيحين. كما تتحقق الاختبارات من عدم تغيير بيانات الـfixture أثناء عملية المطابقة ومن عقد `REPEATABLE READ` و`READ ONLY`.

القرار: **مقبول كإثبات تقني read-only للقواعد القابلة للعزل، وليس اعتماداً محاسبياً أو إنتاجياً، ولا تفويضاً للتحويلات المحلية.**

## 2. ما تغير

تغير ملف واحد فقط في نطاق هذه المهمة:

- `src/test/java/com/example/platform/FinancialReconciliationIntegrationTests.java`

أضيفت fixtures واختبارات للحالات القابلة للعزل، مع تنظيف مخصص للمعرفات المولدة. لا توجد تغييرات في Java production أو migrations V1–V18 أو واجهات API أو قواعد accounting.

لإنشاء حالات فساد لا تسمح بها triggers التشغيلية، تستخدم fixtures اتصال PostgreSQL محلياً مع `session_replication_role=replica` داخل setup/cleanup فقط. بقيت قيود `CHECK` و`NOT NULL` و`UNIQUE` فعالة؛ لذلك لم يتم اختلاق الحالات التي يمنعها المخطط نفسه. لم يحدث اتصال بقاعدة إنتاج.

## 3. مصفوفة الإثبات

| القاعدة / discrepancy code | النتيجة | الاختبار |
|---|---|---|
| GL-001 / `GL_UNBALANCED_POSTED_ENTRY` | VERIFIED | `detectsGl001UnbalancedPostedEntry` |
| GL-002 / `GL_CURRENCY_OR_PRECISION_MISMATCH` | VERIFIED | `detectsGl002CurrencyOrPrecisionMismatch` |
| GL-004 / `GL_REVERSAL_LINK_OR_INVERSION_MISMATCH` | VERIFIED | `detectsGl004ReversalInversionMismatch` |
| SUBLEDGER-001 / `SUBLEDGER_ORPHAN_MOVEMENT` | VERIFIED | `detectsSubledger001OrphanMovement` |
| SUBLEDGER-002 / `SUBLEDGER_ACCOUNT_MAPPING_MISMATCH` | VERIFIED | `detectsSubledger002AccountMappingMismatch` |
| SUBLEDGER-003 / `SUBLEDGER_LINE_VALUE_MISMATCH` | VERIFIED | `detectsSubledger003LineValueMismatch` |
| SUBLEDGER-004 / `SUBLEDGER_REVERSAL_LINK_MISMATCH` | VERIFIED | `detectsSubledger004ReversalLinkMismatch` |
| SUBLEDGER-005 / `SUBLEDGER_MISSING_MOVEMENT` | VERIFIED | `detectsSubledger005MissingMovement` |
| SUBLEDGER-005 / `SUBLEDGER_DUPLICATE_MOVEMENT` | UNVERIFIED / schema-blocked | `ledger_entry_id` فريد في جدول الحركات؛ لا يمكن إنشاء duplicate دون إسقاط قيد إنتاجي |
| RESERVATION-001 / `RESERVATION_ILLEGAL_STATE` | UNVERIFIED / schema-blocked | قيود حالة الحجز والطوابع تمنع إنشاء الحالة غير القانونية |
| RESERVATION-002 / `RESERVATION_CAPTURE_POSTING_MISMATCH` | VERIFIED | `detectsReservation002CapturePostingMismatch` |
| RESERVATION-003 / `RESERVATION_DUPLICATE_CAPTURE_REFERENCE` | UNVERIFIED / schema-blocked | `capture_ledger_entry_id` فريد |
| OPERATION-001 / `OPERATION_STATE_FIELD_MISMATCH` | UNVERIFIED / schema-blocked | CHECK constraints تمنع الحالة غير المتسقة |
| OPERATION-002 / `OPERATION_FINANCIAL_EFFECT_MISMATCH` | VERIFIED | `detectsOperation002FinancialEffectMismatch` |
| OPERATION-003 / `OPERATION_FAILED_WITH_FINANCIAL_EFFECT` | VERIFIED | `detectsOperation003FailedWithFinancialEffect` |
| OPERATION-004 / `OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH` | VERIFIED | `detectsOperation004RecoveryEquivalenceMismatch` |
| OPERATION-005 / `OPERATION_REVERSAL_LINK_MISMATCH` | VERIFIED | `detectsOperation005ReversalLinkMismatch` |

النتيجة العملية: **13 من 17 discrepancy paths مثبتة مباشرة**، بينما 4 paths موثقة كـUNVERIFIED بسبب قيود المخطط التي تمنع إنشاء الحالة الفاسدة بالطريقة الآمنة. عدد `ruleId` المميز في الخدمة ما زال 16 لأن SUBLEDGER-005 يملك discrepancy codes اثنين.

## 4. اختبارات السلامة والعزل

تتضمن المجموعة:

- baseline سليم لكل حالة قابلة للعزل قبل إدخال التناقض؛
- التحقق من finding على معرف fixture نفسه، دون الخلط مع بيانات اختبارات أخرى في قاعدة الاختبار؛
- مقارنة snapshot قبل وبعد `service.reconcile(...)`؛
- التحقق من `REPEATABLE READ` و`READ ONLY`؛
- التحقق من أن محاولة DML داخل معاملة read-only مرفوضة؛
- التحقق من resolve الوصف العربي `ar-EG`؛
- التحقق من أن كل finding يحمل `reconciliationRunId` الصحيح.

## 5. الأوامر والنتائج الفعلية

### ترجمة الاختبارات

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
./mvnw -B -DskipTests test-compile
```

النتيجة: `BUILD SUCCESS`.

### الاختبار المركز النهائي

```bash
export TEST_DATABASE_PASSWORD='platform_test'
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=FinancialReconciliationIntegrationTests test
```

النتيجة النهائية: `Tests run: 17, Failures: 0, Errors: 0, Skipped: 0`، `BUILD SUCCESS`.

تمت إعادة تشغيله بعد عزل baseline عن findings الناتجة من اختبارات أخرى، وبقيت النتيجة ناجحة.

### مجموعة التحقق الكاملة

```bash
./mvnw -B verify
```

المحاولة الأولى كشفت فشلين في assertions baseline العالمية داخل اختبار المطابقة، لأن الاختبار كان يرى findings من بيانات اختبارات أخرى في نفس قاعدة الاختبار. تم تعديل assertion ليقصر المقارنة على معرفات fixture الحالي، دون تعديل production. بعد ذلك:

- `Tests run: 167`
- `Failures: 0`
- `Errors: 0`
- `Skipped: 0`
- `BUILD SUCCESS`

ظهرت في سجل المجموعة رسائل `Connection refused` على `127.0.0.1:1` ضمن اختبارات dev التي تتحقق من سلوك فشل الاتصال؛ لم تكن failures أو errors نهائية، والمجموعة انتهت بنجاح.

### فحص diff

```bash
git diff --check
```

النتيجة: نجاح دون مخرجات خطأ.

## 6. المخاطر والحدود المتبقية

- الاختبارات تثبت predicates والاستعلامات الحالية، ولا تثبت صحة policy المحاسبية أو الجاهزية التنظيمية.
- أربع حالات غير مثبتة مباشرة لأن قيود المخطط تمنع الحالة غير الصالحة: duplicate movement، illegal reservation state، duplicate capture reference، وoperation state-field mismatch.
- fixtures تستخدم صلاحية test-only محلية لتعطيل triggers أثناء إدخال بيانات الفساد؛ لا ينبغي نقل هذا الأسلوب إلى production أو إلى migration.
- لا يوجد إصلاح تلقائي، ولا كتابة audit، ولا API عام للمطابقة.
- لا يزال يلزم قرار مهني مستقل قبل تشغيل المطابقة على بيانات حقيقية أو اعتبار findings أساساً لعلاج مالي.

## 7. التغييرات السابقة المحفوظة

تم الحفاظ على كل التغييرات الموجودة قبل هذه المهمة، بما فيها V18، تقارير المهام السابقة، وتغييرات localization وtransaction-engine والاختبارات السابقة. لم تُستخدم أوامر Git تدميرية، ولم تُعدل migrations السابقة.

## 8. الخطوة التالية الوحيدة الموصى بها

إجراء مراجعة محاسبية/تشغيلية واعتماد رسمي للقواعد الأربع غير القابلة لإعادة الإنتاج تحت القيود الحالية، ثم تحديد ما إذا كان المطلوب إضافة مسار اختبار مخطط مستقل (مثل نسخة snapshot أو أدوات validation مخصصة) قبل أي تشغيل على بيانات حقيقية؛ لا تُنفذ تحويلات محلية في هذه المرحلة.
