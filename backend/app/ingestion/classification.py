from pathlib import PurePath


def classify_document(filename: str, text: str) -> str:
    haystack = f'{PurePath(filename).stem} {text[:4000]}'.lower()
    if any(token in haystack for token in ('invoice', 'فاتورة', 'bill')):
        return 'invoice'
    if any(token in haystack for token in ('policy', 'سياسة', 'procedure')):
        return 'policy'
    if any(token in haystack for token in ('financial', 'finance', 'ميزانية', 'revenue', 'ربح')):
        return 'financial_report'
    return 'general'
