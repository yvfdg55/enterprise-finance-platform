from app.ingestion.parsers.base import DocumentParser, ParseResult, ParsedElement
from app.ingestion.parsers.csv_parser import CSVParser
from app.ingestion.parsers.docx_parser import DOCXParser
from app.ingestion.parsers.pdf_parser import NullOCRProvider, PDFParser, PaddleOCRProvider
from app.ingestion.parsers.xlsx_parser import XLSXParser


def parser_registry():
    parsers = (PDFParser(), DOCXParser(), XLSXParser(), CSVParser())
    return {extension: parser for parser in parsers for extension in parser.extensions}


__all__ = ['CSVParser', 'DOCXParser', 'DocumentParser', 'NullOCRProvider', 'PDFParser', 'PaddleOCRProvider', 'ParseResult', 'ParsedElement', 'XLSXParser', 'parser_registry']
