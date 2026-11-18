from pathlib import Path

from app.ingestion.parsers.base import DocumentParser, ParseResult, ParsedElement
from app.ingestion.parsers.language import detect_language


class XLSXParser(DocumentParser):
    extensions = ('.xlsx',)

    def parse(self, data: bytes, filename: str) -> ParseResult:
        from io import BytesIO
        from openpyxl import load_workbook
        workbook = load_workbook(BytesIO(data), read_only=True, data_only=True)
        elements: list[ParsedElement] = []
        index = 0
        for sheet in workbook.worksheets:
            for row_number, row in enumerate(sheet.iter_rows(values_only=True), start=1):
                values = [str(value) if value is not None else '' for value in row]
                if not any(value.strip() for value in values):
                    continue
                content = ' | '.join(values)
                elements.append(ParsedElement(index, 'spreadsheet_row', content, sheet_name=sheet.title, row_number=row_number, provenance={'source': 'xlsx_row', 'sheet': sheet.title, 'row': row_number, 'column_count': len(values), 'filename': Path(filename).name}))
                index += 1
        return ParseResult(elements, {'sheets': workbook.sheetnames, 'row_count': len(elements), 'parser': 'openpyxl'}, detect_language(' '.join(e.content for e in elements)))
