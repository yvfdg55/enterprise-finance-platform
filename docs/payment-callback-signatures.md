# توقيع callbacks لمزودي الدفع

التكامل الخارجي غير مفعّل افتراضيًا. عند اعتماد مزود رسمي، يضبط التشغيل:

```text
PAYMENT_CALLBACK_SIGNATURE_MODE=hmac
PAYMENT_CALLBACK_HMAC_SECRETS=PROVIDER_CODE=<base64-secret>;SECOND_PROVIDER=<base64-secret>
```

يجب أن يكون لكل مزود سر مختلف بطول لا يقل عن 256 بت، وأن يأتي السر من مدير أسرار أو متغير بيئة محقون آمنًا؛ لا يُحفظ في المستودع أو ملفات الإعدادات المرفوعة.

يُحسب التوقيع باستخدام `HMAC-SHA256` على الرسالة النصية UTF-8 التالية، مع فواصل أسطر حرفية:

```text
providerCode + "\\n" + providerEventId + "\\n" + payloadDigest
```

تُرسل النتيجة بترميز Base64. يُرفض callback إذا كان المزود غير مهيأ، أو التوقيع غير صحيح، أو كان إعداد السر غير صالح. بعد نجاح التحقق يستمر `PaymentProviderCallbackService` في تطبيق منع إعادة التشغيل والتعارض على `(providerCode, providerEventId)`.

يبقى الوضع الافتراضي `disabled` ويفشل مغلقًا حتى لا تُقبل callbacks غير موثقة قبل اعتماد السر وعقد المزود وإعداد endpoint خارجي مناسب.

## Endpoint الاستقبال

يستقبل التطبيق callback عبر:

```text
POST /api/payments/providers/{providerCode}/callbacks
```

وبحمولة JSON تحتوي `providerEventId` و`paymentId` و`payloadDigest` و`signature`. يعيد endpoint مرجع Inbox وحالة `RECEIVED` فقط؛ لا ينفذ أثرًا ماليًا ولا يغير حالة طلب الدفع. إعادة إرسال الحدث نفسه بنفس البصمة تعيد السجل نفسه، أما اختلاف البصمة فيُرفض كتعارض replay.
