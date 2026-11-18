from pathlib import Path

from app.ingestion.parsers.base import DocumentParser, ParseResult, ParsedElement
from app.ingestion.parsers.language import detect_language


class OCRProvider:
    def extract_page(self, image_bytes: bytes, page_number: int) -> list[ParsedElement]:
        raise NotImplementedError


class NullOCRProvider(OCRProvider):
    def extract_page(self, image_bytes: bytes, page_number: int) -> list[ParsedElement]:
        return []


class PaddleOCRProvider(OCRProvider):
    """Optional adapter; install PaddleOCR and its runtime in OCR-enabled deployments."""

    def __init__(self) -> None:
        from paddleocr import PaddleOCR  # type: ignore
        self.engine = PaddleOCR(use_angle_cls=True, lang='en')

    def extract_page(self, image_bytes: bytes, page_number: int) -> list[ParsedElement]:
        import tempfile
        with tempfile.NamedTemporaryFile(suffix='.png') as handle:
            handle.write(image_bytes)
            handle.flush()
            result = self.engine.ocr(handle.name, cls=True)
        lines: list[ParsedElement] = []
        for index, item in enumerate(result[0] or []):
            text = item[1][0]
            lines.append(ParsedElement(index, 'ocr_text', text, page_number=page_number, provenance={'source': 'ocr', 'page': page_number, 'confidence': item[1][1]}))
        return lines


class PDFParser(DocumentParser):
    extensions = ('.pdf',)

    def __init__(self, ocr_provider: OCRProvider | None = None) -> None:
        self.ocr_provider = ocr_provider or NullOCRProvider()

    def parse(self, data: bytes, filename: str) -> ParseResult:
        import fitz  # PyMuPDF
        document = fitz.open(stream=data, filetype='pdf')
        elements: list[ParsedElement] = []
        scanned_pages = 0
        index = 0
        for page_index, page in enumerate(document):
            page_number = page_index + 1
            text = page.get_text('text').strip()
            if text:
                elements.append(ParsedElement(index, 'text', text, page_number=page_number, provenance={'source': 'pdf_text', 'page': page_number, 'filename': Path(filename).name}))
                index += 1
            else:
                scanned_pages += 1
                pixmap = page.get_pixmap(matrix=fitz.Matrix(1.5, 1.5), alpha=False)
                ocr_elements = self.ocr_provider.extract_page(pixmap.tobytes('png'), page_number)
                for element in ocr_elements:
                    element.element_index = index
                    elements.append(element)
                    index += 1
        return ParseResult(elements, {'pages': len(document), 'scanned_pages': scanned_pages, 'parser': 'pymupdf'}, detect_language(' '.join(e.content for e in elements)))
