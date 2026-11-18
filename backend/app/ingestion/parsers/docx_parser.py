from pathlib import Path

from app.ingestion.parsers.base import DocumentParser, ParseResult, ParsedElement
from app.ingestion.parsers.language import detect_language


class DOCXParser(DocumentParser):
    extensions = ('.docx',)

    def parse(self, data: bytes, filename: str) -> ParseResult:
        from io import BytesIO
        from docx import Document as WordDocument
        document = WordDocument(BytesIO(data))
        elements: list[ParsedElement] = []
        index = 0
        for paragraph_index, paragraph in enumerate(document.paragraphs, start=1):
            text = paragraph.text.strip()
            if text:
                elements.append(ParsedElement(index, 'paragraph', text, provenance={'source': 'docx_paragraph', 'paragraph': paragraph_index, 'filename': Path(filename).name}))
                index += 1
        for table_index, table in enumerate(document.tables, start=1):
            for row_index, row in enumerate(table.rows, start=1):
                values = [cell.text.strip() for cell in row.cells]
                content = ' | '.join(values)
                elements.append(ParsedElement(index, 'table_row', content, row_number=row_index, provenance={'source': 'docx_table', 'table': table_index, 'row': row_index, 'columns': len(values), 'filename': Path(filename).name}))
                index += 1
        return ParseResult(elements, {'paragraphs': len(document.paragraphs), 'tables': len(document.tables), 'parser': 'python-docx'}, detect_language(' '.join(e.content for e in elements)))
