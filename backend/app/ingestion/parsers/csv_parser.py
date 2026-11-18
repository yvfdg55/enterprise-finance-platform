import csv
import io
from pathlib import Path

from app.ingestion.parsers.base import DocumentParser, ParseResult, ParsedElement
from app.ingestion.parsers.language import detect_language


class CSVParser(DocumentParser):
    extensions = ('.csv',)

    def parse(self, data: bytes, filename: str) -> ParseResult:
        text = data.decode('utf-8-sig')
        reader = csv.reader(io.StringIO(text))
        elements: list[ParsedElement] = []
        index = 0
        for row_number, row in enumerate(reader, start=1):
            values = [value.strip() for value in row]
            if not any(values):
                continue
            elements.append(ParsedElement(index, 'csv_row', ' | '.join(values), row_number=row_number, provenance={'source': 'csv_row', 'row': row_number, 'columns': len(values), 'filename': Path(filename).name}))
            index += 1
        return ParseResult(elements, {'rows': len(elements), 'parser': 'python-csv'}, detect_language(' '.join(e.content for e in elements)))
