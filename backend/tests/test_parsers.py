from io import BytesIO

import fitz
from docx import Document as WordDocument
from openpyxl import Workbook

from app.ingestion.parsers import CSVParser, DOCXParser, PDFParser, XLSXParser
from app.ingestion.validation import UploadValidationError, validate_upload


def test_pdf_parser_preserves_page_provenance():
    pdf = fitz.open()
    page = pdf.new_page()
    page.insert_text((72, 72), 'Revenue report')
    result = PDFParser().parse(pdf.tobytes(), 'report.pdf')
    assert result.elements[0].page_number == 1
    assert result.elements[0].provenance['source'] == 'pdf_text'
    assert result.detected_language == 'en'


def test_docx_parser_preserves_table_rows():
    document = WordDocument()
    document.add_paragraph('Financial policy')
    table = document.add_table(rows=1, cols=2)
    table.rows[0].cells[0].text = 'Revenue'
    table.rows[0].cells[1].text = '100'
    buffer = BytesIO()
    document.save(buffer)
    result = DOCXParser().parse(buffer.getvalue(), 'policy.docx')
    row = next(element for element in result.elements if element.element_type == 'table_row')
    assert row.row_number == 1
    assert 'Revenue | 100' == row.content
    assert row.provenance['source'] == 'docx_table'


def test_xlsx_parser_preserves_sheet_and_row():
    workbook = Workbook()
    sheet = workbook.active
    sheet.title = 'Actuals'
    sheet.append(['Account', 'Amount'])
    sheet.append(['Revenue', 100])
    buffer = BytesIO()
    workbook.save(buffer)
    result = XLSXParser().parse(buffer.getvalue(), 'actuals.xlsx')
    row = next(element for element in result.elements if element.row_number == 2)
    assert row.sheet_name == 'Actuals'
    assert row.provenance['row'] == 2


def test_csv_parser_preserves_row_numbers_and_validation():
    result = CSVParser().parse('Account,Amount\nRevenue,100\n'.encode(), 'actuals.csv')
    assert result.elements[1].row_number == 2
    assert result.elements[1].provenance['columns'] == 2
    try:
        validate_upload('../unsafe.csv', 'text/csv', b'a,b\n', 1024)
    except UploadValidationError:
        pass
    else:
        raise AssertionError('path traversal filename should be rejected')
