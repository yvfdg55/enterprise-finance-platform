from dataclasses import dataclass, field
from typing import Any, Protocol


@dataclass(slots=True)
class ParsedElement:
    element_index: int
    element_type: str
    content: str
    page_number: int | None = None
    sheet_name: str | None = None
    row_number: int | None = None
    column_name: str | None = None
    provenance: dict[str, Any] = field(default_factory=dict)


@dataclass(slots=True)
class ParseResult:
    elements: list[ParsedElement]
    metadata: dict[str, Any]
    detected_language: str


class DocumentParser(Protocol):
    extensions: tuple[str, ...]

    def parse(self, data: bytes, filename: str) -> ParseResult: ...
